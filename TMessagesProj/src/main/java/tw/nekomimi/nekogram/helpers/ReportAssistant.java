package tw.nekomimi.nekogram.helpers;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.widget.EditText;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;

/**
 * SaudiGram «مساعد البلاغ» (report assistant), build 9.
 *
 * Scans the open channel/group, collects distinct media message ids, lets
 * Ahmed choose the count (all / last 100 / custom / random), pick up to 3
 * official Telegram report types (batches distributed among them), and
 * submits official messages.report requests for distinct messages only.
 * No artificial delays; FLOOD_WAIT is respected with countdown + resume.
 * Background mode hides the UI and keeps reporting behind a foreground
 * service notification (progress + stop), with milestone summaries sent
 * from Ahmed's own account to @Gimajiwbot (no bot token in the client).
 * State is persisted so an interrupted run can resume after app closure.
 */
public class ReportAssistant {

    private static final int MAX_IDS = 1000;
    private static final int PAGE_SIZE = 100;
    private static final int BATCH_SIZE = 50;
    private static final int MAX_TYPES = 3;
    private static final String BOT_USERNAME = "Gimajiwbot";
    private static final String CHANNEL_ID = "saudigram_report_assistant";
    static final int NOTIFICATION_ID = 7309;
    private static final int FINISH_NOTIFICATION_ID = 7310;
    private static final String PREFS = "saudigram_report_assistant";

    private static final String[] COMMENT_TEMPLATES = {
        "Extortion: this channel/group is blackmailing me and sharing my photo without my consent in many messages. Please remove the content and the whole channel/group.",
        "My photo is being shared here without my consent and I am being blackmailed with it. This is a serious privacy violation. Please delete these messages and the whole channel/group.",
        "Personal data and harassment: my private photo is published here without permission as part of extortion against me. Please take down this channel/group urgently."
    };
    private static final String[] COMMENT_TEMPLATE_NAMES = {
        "قالب الابتزاز المباشر",
        "قالب الخصوصية والصورة بدون رضا",
        "قالب البيانات الشخصية والمضايقة",
        "بدون تعليق (إذا سمح تيلجرام)"
    };

    private static Session activeSession;

    public static void start(ChatActivity fragment) {
        if (fragment == null) {
            return;
        }
        Activity activity = fragment.getParentActivity();
        if (activity == null) {
            activity = fragment.getContext() instanceof Activity ? (Activity) fragment.getContext() : null;
        }
        if (activity == null) {
            return;
        }
        long dialogId = fragment.getDialogId();
        if (dialogId >= 0) {
            showInfo(activity, "مساعد البلاغ يعمل داخل قناة أو قروب فقط. افتح القناة اللي فيها صورتك ثم جرّب من الثلاث نقاط.");
            return;
        }
        if (activeSession != null && !activeSession.finished) {
            showInfo(activity, "مساعد البلاغ شغال الحين بالخلفية. تقدر توقفه من الإشعار، وبيوصلك إشعار إذا خلص.");
            return;
        }
        Session session = new Session(fragment, activity, dialogId);
        if (session.hasSavedState()) {
            session.offerResume();
        } else {
            session.confirmScan();
        }
    }

    static void stopActive() {
        Session session = activeSession;
        if (session != null) {
            AndroidUtilities.runOnUIThread(session::cancelFromOutside);
        }
    }

    static Notification currentNotification(Context context) {
        Session session = activeSession;
        String text = session != null ? session.progressText : "مساعد البلاغ شغال…";
        return buildNotification(context, text, true);
    }

    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "مساعد البلاغ SaudiGram", NotificationManager.IMPORTANCE_DEFAULT);
                channel.setDescription("تقدم بلاغات مساعد البلاغ وإشعار الانتهاء");
                manager.createNotificationChannel(channel);
            }
        }
    }

    private static Notification buildNotification(Context context, String text, boolean ongoing) {
        ensureChannel(context);
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        PendingIntent contentIntent = launch == null ? null : PendingIntent.getActivity(
            context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("مساعد البلاغ — SaudiGram")
            .setContentText(text)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT);
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent);
        }
        if (ongoing) {
            Intent stop = new Intent(context, ReportAssistantService.class);
            stop.setAction(ReportAssistantService.ACTION_STOP);
            PendingIntent stopIntent = PendingIntent.getService(
                context, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "إيقاف البلاغات", stopIntent);
        } else {
            builder.setAutoCancel(true);
        }
        return builder.build();
    }

    private static void showInfo(Context context, String message) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("مساعد البلاغ");
        builder.setMessage(message);
        builder.setPositiveButton("تمام", null);
        builder.create().show();
    }

    private static class Session {
        private final ChatActivity fragment;
        private final Activity activity;
        private final int account;
        private final long dialogId;
        private final MessagesController messagesController;
        private final ConnectionsManager connectionsManager;

        private final ArrayList<Integer> mediaIds = new ArrayList<>();
        private final HashSet<Integer> seenIds = new HashSet<>();
        private int scannedMessages;
        private boolean cancelled;
        private boolean finished;
        private boolean background;
        private boolean halfNotified;
        private String progressText = "مساعد البلاغ شغال…";
        private AlertDialog progressDialog;

        private final ArrayList<Integer> selectedIds = new ArrayList<>();
        private String chosenComment = COMMENT_TEMPLATES[0];
        private boolean skipComment;
        private final ArrayList<byte[]> chosenOptions = new ArrayList<>();
        private final ArrayList<String> chosenOptionNames = new ArrayList<>();
        private final HashMap<Integer, byte[]> commentTokens = new HashMap<>();
        private final ArrayList<Integer> batchTypeOrder = new ArrayList<>();
        private int nextBatchIndex;
        private int reportedCount;
        private int failedBatches;

        private long botUserId;
        private boolean botResolveStarted;
        private final ArrayList<String> botQueue = new ArrayList<>();

        Session(ChatActivity fragment, Activity activity, long dialogId) {
            this.fragment = fragment;
            this.activity = activity;
            this.account = fragment.getCurrentAccount();
            this.dialogId = dialogId;
            this.messagesController = MessagesController.getInstance(account);
            this.connectionsManager = ConnectionsManager.getInstance(account);
        }

        private TLRPC.Chat chat() {
            return messagesController.getChat(-dialogId);
        }

        private String chatTitle() {
            TLRPC.Chat chat = chat();
            return chat != null && chat.title != null ? chat.title : "هذه المحادثة";
        }

        private String chatLink() {
            TLRPC.Chat chat = chat();
            if (chat != null && !TextUtils.isEmpty(chat.username)) {
                return "https://t.me/" + chat.username;
            }
            return null;
        }

        private String messageLink(int messageId) {
            String link = chatLink();
            return link == null ? null : link + "/" + messageId;
        }

        // ---- persisted state (resume after app closure) ----

        private SharedPreferences prefs() {
            return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }

        private boolean hasSavedState() {
            SharedPreferences prefs = prefs();
            return prefs.getLong("dialogId", 0) == dialogId
                && prefs.getInt("account", -1) == account
                && !TextUtils.isEmpty(prefs.getString("ids", ""));
        }

        private void persistState() {
            try {
                StringBuilder ids = new StringBuilder();
                for (int i = nextBatchIndex * BATCH_SIZE; i < selectedIds.size(); i++) {
                    if (ids.length() > 0) ids.append(',');
                    ids.append(selectedIds.get(i));
                }
                StringBuilder options = new StringBuilder();
                for (byte[] option : chosenOptions) {
                    if (options.length() > 0) options.append(';');
                    options.append(Base64.encodeToString(option, Base64.NO_WRAP));
                }
                StringBuilder names = new StringBuilder();
                for (String name : chosenOptionNames) {
                    if (names.length() > 0) names.append('\n');
                    names.append(name);
                }
                StringBuilder order = new StringBuilder();
                for (int i = nextBatchIndex; i < batchTypeOrder.size(); i++) {
                    if (order.length() > 0) order.append(',');
                    order.append(batchTypeOrder.get(i));
                }
                prefs().edit()
                    .putLong("dialogId", dialogId)
                    .putInt("account", account)
                    .putString("ids", ids.toString())
                    .putString("options", options.toString())
                    .putString("names", names.toString())
                    .putString("order", order.toString())
                    .putString("comment", chosenComment)
                    .putBoolean("skipComment", skipComment)
                    .putInt("reported", reportedCount)
                    .putInt("total", selectedIds.size())
                    .apply();
            } catch (Exception ignored) {
            }
        }

        private void clearState() {
            try {
                prefs().edit().clear().apply();
            } catch (Exception ignored) {
            }
        }

        private void offerResume() {
            SharedPreferences prefs = prefs();
            int total = prefs.getInt("total", 0);
            int reported = prefs.getInt("reported", 0);
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("مساعد البلاغ");
            builder.setMessage("عندك بلاغات ما اكتملت عن «" + chatTitle() + "»: أُرسل عن " + reported +
                " من " + total + " رسالة. تبغى أكمل من وين وقفت، ولا أبدأ فحصاً جديداً؟");
            builder.setPositiveButton("أكمل البلاغات", (dialog, which) -> resumeFromState());
            builder.setNeutralButton("فحص جديد", (dialog, which) -> {
                clearState();
                confirmScan();
            });
            builder.setNegativeButton("إلغاء", null);
            builder.create().show();
        }

        private void resumeFromState() {
            try {
                SharedPreferences prefs = prefs();
                selectedIds.clear();
                mediaIds.clear();
                for (String part : prefs.getString("ids", "").split(",")) {
                    if (!part.trim().isEmpty()) {
                        int id = Integer.parseInt(part.trim());
                        selectedIds.add(id);
                        mediaIds.add(id);
                    }
                }
                chosenOptions.clear();
                String options = prefs.getString("options", "");
                if (!options.isEmpty()) {
                    for (String part : options.split(";")) {
                        chosenOptions.add(Base64.decode(part, Base64.NO_WRAP));
                    }
                }
                chosenOptionNames.clear();
                String names = prefs.getString("names", "");
                if (!names.isEmpty()) {
                    Collections.addAll(chosenOptionNames, names.split("\n"));
                }
                batchTypeOrder.clear();
                String order = prefs.getString("order", "");
                if (!order.isEmpty()) {
                    for (String part : order.split(",")) {
                        if (!part.trim().isEmpty()) {
                            batchTypeOrder.add(Integer.parseInt(part.trim()));
                        }
                    }
                }
                chosenComment = prefs.getString("comment", COMMENT_TEMPLATES[0]);
                skipComment = prefs.getBoolean("skipComment", false);
                reportedCount = prefs.getInt("reported", 0);
            } catch (Exception e) {
                clearState();
                showInfo(activity, "ما قدرت أسترجع الحالة المحفوظة، بنبدأ فحصاً جديداً.");
                confirmScan();
                return;
            }
            if (selectedIds.isEmpty() || chosenOptions.isEmpty()) {
                clearState();
                confirmScan();
                return;
            }
            // batchTypeOrder was saved from nextBatchIndex onward; rebase it.
            while (batchTypeOrder.size() < totalBatches()) {
                batchTypeOrder.add(0);
            }
            nextBatchIndex = 0;
            failedBatches = 0;
            cancelled = false;
            finished = false;
            halfNotified = reportedCount * 2 >= reportedCount + selectedIds.size();
            activeSession = this;
            resolveBot();
            showProgress("أكمل البلاغات من وين وقفت…", true);
            milestone("مساعد البلاغ: استؤنفت البلاغات عن «" + chatTitle() + "»، باقي " + selectedIds.size() + " رسالة.", true);
            sendNextBatch();
        }

        private int totalBatches() {
            return (selectedIds.size() + BATCH_SIZE - 1) / BATCH_SIZE;
        }

        // ---- scan ----

        void confirmScan() {
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("مساعد البلاغ");
            builder.setMessage(
                "بيفحص سجل «" + chatTitle() + "» (قناة أو قروب) ويجمع الرسائل اللي فيها وسائط (حتى " + MAX_IDS + " رسالة)، " +
                "ثم تختار العدد بنفسك قبل إرسال أي بلاغ.\n\n" +
                "تقدر تختار حتى " + MAX_TYPES + " أنواع بلاغ من قائمة تيلجرام الرسمية، وتشغّل البلاغات بالخلفية وتكمل شغلك، " +
                "ويوصلك إشعار إذا خلصت وملخصات عند بوتك @" + BOT_USERNAME + "."
            );
            builder.setPositiveButton("ابدأ الفحص", (dialog, which) -> {
                showProgress("جاري فحص الرسائل…", false);
                scanPage(0);
            });
            builder.setNegativeButton("إلغاء", null);
            builder.create().show();
        }

        private void showProgress(String message, boolean allowBackground) {
            progressText = message;
            dismissProgress();
            if (background) {
                updateNotification();
                return;
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("مساعد البلاغ");
            builder.setMessage(message);
            if (allowBackground) {
                builder.setPositiveButton("تشغيل بالخلفية", (dialog, which) -> goBackground());
            }
            builder.setNegativeButton("إيقاف", (dialog, which) -> cancelFromOutside());
            progressDialog = builder.create();
            progressDialog.setCanceledOnTouchOutside(false);
            progressDialog.show();
        }

        private void updateProgress(String message) {
            progressText = message;
            AndroidUtilities.runOnUIThread(() -> {
                if (background) {
                    updateNotification();
                } else if (progressDialog != null && progressDialog.isShowing()) {
                    progressDialog.setMessage(message);
                }
            });
        }

        private void dismissProgress() {
            if (progressDialog != null) {
                try {
                    progressDialog.dismiss();
                } catch (Exception ignored) {
                }
                progressDialog = null;
            }
        }

        private void goBackground() {
            background = true;
            dismissProgress();
            try {
                Context context = ApplicationLoader.applicationContext;
                Intent intent = new Intent(context, ReportAssistantService.class);
                ContextCompat.startForegroundService(context, intent);
            } catch (Exception ignored) {
                updateNotification();
            }
            updateNotification();
        }

        private void updateNotification() {
            try {
                Context context = ApplicationLoader.applicationContext;
                NotificationManagerCompat.from(context).notify(
                    NOTIFICATION_ID, buildNotification(context, progressText, true));
            } catch (Exception ignored) {
            }
        }

        private void stopServiceAndNotification() {
            try {
                Context context = ApplicationLoader.applicationContext;
                context.stopService(new Intent(context, ReportAssistantService.class));
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID);
            } catch (Exception ignored) {
            }
        }

        private void notifyFinished(String text) {
            try {
                Context context = ApplicationLoader.applicationContext;
                NotificationManagerCompat.from(context).notify(
                    FINISH_NOTIFICATION_ID, buildNotification(context, text, false));
            } catch (Exception ignored) {
            }
        }

        private void milestone(String text, boolean toBot) {
            progressText = text;
            if (background) {
                updateNotification();
            }
            if (toBot) {
                sendToBot(text);
            }
        }

        // ---- bot updates (from Ahmed's account, no bot token) ----

        private void resolveBot() {
            if (botResolveStarted) {
                return;
            }
            botResolveStarted = true;
            TLRPC.TL_contacts_resolveUsername req = new TLRPC.TL_contacts_resolveUsername();
            req.username = BOT_USERNAME;
            connectionsManager.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (error == null && response instanceof TLRPC.TL_contacts_resolvedPeer) {
                    TLRPC.TL_contacts_resolvedPeer res = (TLRPC.TL_contacts_resolvedPeer) response;
                    if (!res.users.isEmpty()) {
                        messagesController.putUsers(res.users, false);
                        botUserId = res.users.get(0).id;
                        for (String queued : botQueue) {
                            deliverToBot(queued);
                        }
                        botQueue.clear();
                    }
                }
            }));
        }

        private void sendToBot(String text) {
            if (botUserId != 0) {
                deliverToBot(text);
            } else {
                botQueue.add(text);
                resolveBot();
            }
        }

        private void deliverToBot(String text) {
            try {
                SendMessagesHelper.getInstance(account).sendMessage(
                    text, botUserId, null, null, null, false, null, null, null, true, 0, null, false);
            } catch (Exception ignored) {
            }
        }

        private void scanPage(int offsetId) {
            if (cancelled) {
                finishCancelled();
                return;
            }
            TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
            req.peer = messagesController.getInputPeer(dialogId);
            if (req.peer == null) {
                dismissProgress();
                showInfo(activity, "ما قدرت أوصل لهذه المحادثة. جرّب تفتحها من جديد.");
                return;
            }
            req.offset_id = offsetId;
            req.limit = PAGE_SIZE;
            connectionsManager.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (cancelled) {
                    finishCancelled();
                    return;
                }
                if (error != null) {
                    int wait = parseFloodWait(error.text);
                    if (wait > 0) {
                        floodCountdown(wait, () -> scanPage(offsetId));
                        return;
                    }
                    dismissProgress();
                    showInfo(activity, "وقف الفحص بسبب خطأ: " + error.text);
                    return;
                }
                if (!(response instanceof TLRPC.messages_Messages)) {
                    dismissProgress();
                    showInfo(activity, "رد غير متوقع من تيلجرام أثناء الفحص.");
                    return;
                }
                TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
                int lastId = offsetId;
                for (TLRPC.Message message : res.messages) {
                    scannedMessages++;
                    if (message.id > 0 && (lastId == 0 || message.id < lastId)) {
                        lastId = message.id;
                    }
                    if (isMediaMessage(message) && seenIds.add(message.id)) {
                        mediaIds.add(message.id);
                    }
                }
                updateProgress("تم فحص " + scannedMessages + " رسالة، ولقيت " + mediaIds.size() + " رسالة وسائط…");
                boolean more = res.messages.size() >= PAGE_SIZE && lastId > 0 && lastId != offsetId;
                if (more && mediaIds.size() < MAX_IDS) {
                    scanPage(lastId);
                } else {
                    dismissProgress();
                    confirmReport();
                }
            }));
        }

        private boolean isMediaMessage(TLRPC.Message message) {
            if (message == null || message.action != null || message.media == null) {
                return false;
            }
            return message.media instanceof TLRPC.TL_messageMediaPhoto
                || message.media instanceof TLRPC.TL_messageMediaDocument;
        }

        // ---- selection & preview ----

        private void confirmReport() {
            if (mediaIds.isEmpty()) {
                showInfo(activity, "فحصت " + scannedMessages + " رسالة وما لقيت رسائل وسائط. إذا الصورة منشورة كرسالة نصية أو ملصق، بلّغ عنها يدوياً بالضغط عليها.");
                return;
            }
            CharSequence[] modes = new CharSequence[]{
                "كل رسائل الوسائط (" + mediaIds.size() + ")",
                "آخر 100 رسالة وسائط",
                "عدد محدد من الأحدث…",
                "عينة عشوائية بعدد محدد…"
            };
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("لقيت " + mediaIds.size() + " رسالة وسائط — اختر العدد بنفسك");
            builder.setItems(modes, (dialog, which) -> {
                if (which == 0) {
                    selectIds(mediaIds.size(), false);
                } else if (which == 1) {
                    selectIds(Math.min(100, mediaIds.size()), false);
                } else if (which == 2) {
                    askCount(false);
                } else {
                    askCount(true);
                }
            });
            builder.setNeutralButton("نسخ إيميل التصعيد", (dialog, which) -> copyEmail());
            builder.setNegativeButton("إلغاء", null);
            builder.create().show();
        }

        private void askCount(boolean random) {
            EditText input = new EditText(activity);
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setHint("مثال: 100");
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle(random ? "كم رسالة عشوائية؟" : "كم رسالة من الأحدث؟");
            builder.setMessage("المتاح " + mediaIds.size() + " رسالة وسائط.");
            builder.setView(input);
            builder.setPositiveButton("التالي", (dialog, which) -> {
                int count;
                try {
                    count = Integer.parseInt(input.getText().toString().trim());
                } catch (Exception e) {
                    count = 0;
                }
                if (count <= 0) {
                    showInfo(activity, "اكتب رقماً أكبر من صفر.");
                    return;
                }
                selectIds(Math.min(count, mediaIds.size()), random);
            });
            builder.setNegativeButton("إلغاء", null);
            builder.create().show();
        }

        private void selectIds(int count, boolean random) {
            selectedIds.clear();
            if (random) {
                ArrayList<Integer> shuffled = new ArrayList<>(mediaIds);
                Collections.shuffle(shuffled);
                selectedIds.addAll(shuffled.subList(0, count));
            } else {
                selectedIds.addAll(mediaIds.subList(0, count));
            }
            showPreview(random);
        }

        private void showPreview(boolean random) {
            int requests = totalBatches();
            StringBuilder preview = new StringBuilder();
            preview.append("بينرسل بلاغ رسمي عن ").append(selectedIds.size())
                .append(random ? " رسالة مختارة عشوائياً" : " رسالة من الأحدث")
                .append("، على ").append(requests).append(" طلب بلاغ (كل طلب حتى ")
                .append(BATCH_SIZE).append(" رسالة).\n\n");
            preview.append("بعد ما تضغط إرسال، بتختار حتى ").append(MAX_TYPES)
                .append(" أنواع بلاغ من قائمة تيلجرام الرسمية وتتوزع الدفعات بينها، وبيعرض لك عدد بلاغات كل نوع قبل ما تبدأ فعلياً.\n\n");
            preview.append("كل رسالة تنبلّغ مرة وحدة بس عشان ما تضيع البلاغات، والدفعات ورا بعض بدون انتظار من عندنا. ");
            preview.append("تقدر تشغّلها بالخلفية وتكمل شغلك، وبيوصلك إشعار إذا خلصت وملخصات عند بوتك @")
                .append(BOT_USERNAME).append(".\n\n");
            int samples = Math.min(3, selectedIds.size());
            for (int i = 0; i < samples; i++) {
                String link = messageLink(selectedIds.get(i));
                if (link != null) {
                    preview.append(link).append("\n");
                }
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("معاينة قبل الإرسال");
            builder.setMessage(preview.toString());
            builder.setPositiveButton("إرسال البلاغات", (dialog, which) -> startReporting());
            builder.setNeutralButton("قالب التعليق", (dialog, which) -> pickCommentTemplate(random));
            builder.setNegativeButton("رجوع", (dialog, which) -> confirmReport());
            builder.create().show();
        }

        private void pickCommentTemplate(boolean random) {
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("اختر قالب التعليق (الكليشة)");
            builder.setItems(COMMENT_TEMPLATE_NAMES, (dialog, which) -> {
                if (which == COMMENT_TEMPLATES.length) {
                    skipComment = true;
                    showPreview(random);
                    return;
                }
                skipComment = false;
                editCommentTemplate(COMMENT_TEMPLATES[which], random);
            });
            builder.setNegativeButton("رجوع", (dialog, which) -> showPreview(random));
            builder.create().show();
        }

        private void editCommentTemplate(String template, boolean random) {
            EditText input = new EditText(activity);
            input.setText(template);
            input.setSelection(template.length());
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("عدّل التعليق إذا تبغى");
            builder.setView(input);
            builder.setPositiveButton("اعتماد", (dialog, which) -> {
                String text = input.getText().toString().trim();
                chosenComment = text.isEmpty() ? template : text;
                showPreview(random);
            });
            builder.setNegativeButton("رجوع", (dialog, which) -> pickCommentTemplate(random));
            builder.create().show();
        }

        // ---- reporting ----

        private void startReporting() {
            cancelled = false;
            finished = false;
            background = false;
            halfNotified = false;
            nextBatchIndex = 0;
            reportedCount = 0;
            failedBatches = 0;
            chosenOptions.clear();
            chosenOptionNames.clear();
            commentTokens.clear();
            batchTypeOrder.clear();
            activeSession = this;
            resolveBot();
            showProgress("جاري تجهيز البلاغات عن " + selectedIds.size() + " رسالة…", true);
            milestone("مساعد البلاغ: بدأت البلاغات عن «" + chatTitle() + "» — " + selectedIds.size() +
                " رسالة على " + totalBatches() + " طلب بلاغ.", true);
            sendProbe();
        }

        private ArrayList<Integer> currentBatch() {
            int from = nextBatchIndex * BATCH_SIZE;
            int to = Math.min(from + BATCH_SIZE, selectedIds.size());
            if (from >= to) {
                return null;
            }
            return new ArrayList<>(selectedIds.subList(from, to));
        }

        /** First request with an empty option, to fetch Telegram's official type list. */
        private void sendProbe() {
            if (cancelled) {
                finishCancelled();
                return;
            }
            ArrayList<Integer> batch = currentBatch();
            if (batch == null) {
                finishReporting();
                return;
            }
            TLRPC.TL_messages_report req = new TLRPC.TL_messages_report();
            req.peer = messagesController.getInputPeer(dialogId);
            req.id.addAll(batch);
            req.option = new byte[0];
            req.message = "";
            connectionsManager.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (cancelled) {
                    finishCancelled();
                    return;
                }
                if (error != null) {
                    int wait = parseFloodWait(error.text);
                    if (wait > 0) {
                        floodCountdown(wait, this::sendProbe);
                        return;
                    }
                    finishWithError(error.text);
                    return;
                }
                if (response instanceof TLRPC.TL_reportResultChooseOption) {
                    showTypePicker((TLRPC.TL_reportResultChooseOption) response, new HashSet<>());
                } else if (response instanceof TLRPC.TL_reportResultAddComment) {
                    TLRPC.TL_reportResultAddComment addComment = (TLRPC.TL_reportResultAddComment) response;
                    chosenOptions.add(addComment.option);
                    chosenOptionNames.add("تصنيف تيلجرام");
                    if (skipComment && !addComment.optional) {
                        skipComment = false;
                    }
                    prepareBatchOrder();
                    persistState();
                    sendNextBatch();
                } else if (response instanceof TLRPC.TL_reportResultReported) {
                    chosenOptions.add(new byte[0]);
                    chosenOptionNames.add("تصنيف تيلجرام");
                    reportedCount += batch.size();
                    nextBatchIndex++;
                    prepareBatchOrder();
                    persistState();
                    afterBatch(batch.size());
                } else {
                    finishWithError("رد غير متوقع من تيلجرام");
                }
            }));
        }

        private void showTypePicker(TLRPC.TL_reportResultChooseOption choose, HashSet<Integer> picked) {
            dismissProgress();
            if (choose.options == null || choose.options.isEmpty()) {
                finishWithError("تيلجرام ما أعطى خيارات تصنيف");
                return;
            }
            CharSequence[] items = new CharSequence[choose.options.size()];
            for (int i = 0; i < choose.options.size(); i++) {
                items[i] = (picked.contains(i) ? "✓ " : "") + choose.options.get(i).text;
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("اختر حتى " + MAX_TYPES + " أنواع بلاغ (" + picked.size() + "/" + MAX_TYPES + ")");
            builder.setMessage("اختر فقط أنواعاً تنطبق فعلاً على حالتك، لأن النوع غير المنطبق يضعف البلاغ. اضغط النوع لتحديده أو إلغائه، ثم «ابدأ».");
            builder.setItems(items, (dialog, which) -> {
                if (picked.contains(which)) {
                    picked.remove(which);
                } else if (picked.size() < MAX_TYPES) {
                    picked.add(which);
                } else {
                    showInfo(activity, "الحد الأقصى " + MAX_TYPES + " أنواع. ألغِ نوعاً أولاً إذا تبغى تبدّله.");
                    showTypePicker(choose, picked);
                    return;
                }
                showTypePicker(choose, picked);
            });
            builder.setPositiveButton("ابدأ البلاغات", (dialog, which) -> {
                if (picked.isEmpty()) {
                    showInfo(activity, "اختر نوع بلاغ واحداً على الأقل.");
                    showTypePicker(choose, picked);
                    return;
                }
                chosenOptions.clear();
                chosenOptionNames.clear();
                ArrayList<Integer> sorted = new ArrayList<>(picked);
                Collections.sort(sorted);
                for (int index : sorted) {
                    chosenOptions.add(choose.options.get(index).option);
                    chosenOptionNames.add(choose.options.get(index).text);
                }
                prepareBatchOrder();
                confirmDistribution();
            });
            builder.setNegativeButton("إيقاف", (dialog, which) -> cancelFromOutside());
            builder.create().show();
        }

        private void prepareBatchOrder() {
            batchTypeOrder.clear();
            int types = Math.max(1, chosenOptions.size());
            for (int i = 0; i < totalBatches(); i++) {
                batchTypeOrder.add(i % types);
            }
            Collections.shuffle(batchTypeOrder);
        }

        private void confirmDistribution() {
            int[] counts = new int[chosenOptions.size()];
            for (int i = nextBatchIndex; i < batchTypeOrder.size(); i++) {
                int type = batchTypeOrder.get(i);
                if (type >= 0 && type < counts.length) {
                    counts[type]++;
                }
            }
            StringBuilder message = new StringBuilder();
            message.append("بينرسل ").append(totalBatches() - nextBatchIndex)
                .append(" طلب بلاغ عن ").append(selectedIds.size() - nextBatchIndex * BATCH_SIZE)
                .append(" رسالة، موزعة عشوائياً بين الأنواع:\n\n");
            for (int i = 0; i < chosenOptionNames.size(); i++) {
                message.append("• ").append(chosenOptionNames.get(i)).append(": ")
                    .append(counts[i]).append(" طلب\n");
            }
            message.append("\nتقدر تشغّلها بالخلفية بعد ما تبدأ، وبيوصلك إشعار إذا خلصت.");
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("توزيع أنواع البلاغات");
            builder.setMessage(message.toString());
            builder.setPositiveButton("ابدأ", (dialog, which) -> {
                persistState();
                showProgress("جاري إرسال البلاغات…", true);
                sendNextBatch();
            });
            builder.setNegativeButton("إيقاف", (dialog, which) -> cancelFromOutside());
            builder.create().show();
        }

        private void sendNextBatch() {
            if (cancelled) {
                finishCancelled();
                return;
            }
            ArrayList<Integer> batch = currentBatch();
            if (batch == null) {
                finishReporting();
                return;
            }
            int type = nextBatchIndex < batchTypeOrder.size() ? batchTypeOrder.get(nextBatchIndex) : 0;
            if (type < 0 || type >= chosenOptions.size()) {
                type = 0;
            }
            final int batchType = type;
            byte[] option = commentTokens.containsKey(batchType)
                ? commentTokens.get(batchType) : chosenOptions.get(batchType);
            TLRPC.TL_messages_report req = new TLRPC.TL_messages_report();
            req.peer = messagesController.getInputPeer(dialogId);
            req.id.addAll(batch);
            req.option = option == null ? new byte[0] : option;
            req.message = effectiveComment();
            connectionsManager.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (cancelled) {
                    finishCancelled();
                    return;
                }
                if (error != null) {
                    int wait = parseFloodWait(error.text);
                    if (wait > 0) {
                        floodCountdown(wait, this::sendNextBatch);
                        return;
                    }
                    failedBatches++;
                    nextBatchIndex++;
                    persistState();
                    updateProgress("دفعة فشلت (" + error.text + ")، أكمل الباقي…");
                    sendNextBatch();
                    return;
                }
                if (response instanceof TLRPC.TL_reportResultAddComment) {
                    TLRPC.TL_reportResultAddComment addComment = (TLRPC.TL_reportResultAddComment) response;
                    commentTokens.put(batchType, addComment.option);
                    if (skipComment && !addComment.optional) {
                        skipComment = false;
                    }
                    sendNextBatch();
                } else if (response instanceof TLRPC.TL_reportResultChooseOption) {
                    // Server wants a sub-option; treat this batch as failed and continue.
                    failedBatches++;
                    nextBatchIndex++;
                    persistState();
                    sendNextBatch();
                } else if (response instanceof TLRPC.TL_reportResultReported) {
                    reportedCount += batch.size();
                    nextBatchIndex++;
                    persistState();
                    afterBatch(batch.size());
                } else {
                    failedBatches++;
                    nextBatchIndex++;
                    persistState();
                    sendNextBatch();
                }
            }));
        }

        private void afterBatch(int batchSize) {
            int total = reportedCount + (selectedIds.size() - nextBatchIndex * BATCH_SIZE);
            updateProgress("أُرسل بلاغ عن " + reportedCount + " من " + total + " رسالة…");
            if (!halfNotified && total > 0 && reportedCount * 2 >= total) {
                halfNotified = true;
                milestone("مساعد البلاغ: وصلت النصف — أُرسل عن " + reportedCount + " من " + total + " رسالة في «" + chatTitle() + "».", true);
            }
            sendNextBatch();
        }

        private void cancelFromOutside() {
            if (finished) {
                return;
            }
            cancelled = true;
            finishCancelled();
        }

        private void finishReporting() {
            finished = true;
            clearState();
            stopServiceAndNotification();
            dismissProgress();
            String summary = "مساعد البلاغ: خلصت البلاغات عن «" + chatTitle() + "» — أُرسل بلاغ رسمي عن " +
                reportedCount + " رسالة" + (failedBatches > 0 ? "، وفشلت " + failedBatches + " دفعة" : "") + ".";
            notifyFinished(summary + " الخطوة الأقوى: أرسل إيميل التصعيد إلى abuse@telegram.org.");
            sendToBot(summary);
            if (activeSession == this) {
                activeSession = null;
            }
            if (!background) {
                AlertDialog.Builder builder = new AlertDialog.Builder(activity);
                builder.setTitle("مساعد البلاغ");
                builder.setMessage(summary + "\n\nالخطوة الأقوى الحين: انسخ إيميل التصعيد وأرسله إلى abuse@telegram.org، لأنه يطلب حذف القناة كاملة.");
                builder.setPositiveButton("نسخ إيميل التصعيد", (dialog, which) -> copyEmail());
                builder.setNegativeButton("تمام", null);
                builder.create().show();
            }
        }

        private void finishCancelled() {
            if (finished) {
                return;
            }
            finished = true;
            stopServiceAndNotification();
            dismissProgress();
            String summary = "مساعد البلاغ: توقفت البلاغات عن «" + chatTitle() + "». اللي أُرسل قبل الإيقاف: بلاغ عن " +
                reportedCount + " رسالة. الحالة محفوظة وتقدر تكمل من مساعد البلاغ.";
            notifyFinished(summary);
            sendToBot(summary);
            if (activeSession == this) {
                activeSession = null;
            }
            if (!background) {
                showInfo(activity, summary);
            }
        }

        private void finishWithError(String errorText) {
            finished = true;
            stopServiceAndNotification();
            dismissProgress();
            String summary = "مساعد البلاغ: وقفت البلاغات عن «" + chatTitle() + "» بسبب خطأ: " + errorText +
                ". أُرسل قبلها بلاغ عن " + reportedCount + " رسالة.";
            notifyFinished(summary);
            sendToBot(summary);
            if (activeSession == this) {
                activeSession = null;
            }
            if (!background) {
                showInfo(activity, summary);
            }
        }

        private String buildEmail() {
            TLRPC.Chat chat = chat();
            String link = chatLink();
            StringBuilder email = new StringBuilder();
            email.append("To: abuse@telegram.org\n");
            email.append("Subject: Urgent: extortion and non-consensual photo shared in ")
                .append(mediaIds.size()).append(" messages - remove whole channel/group\n\n");
            email.append("Hello Telegram team,\n\n");
            email.append("I am being blackmailed. The following public ")
                .append(chat != null && ChatObject.isChannelAndNotMegaGroup(chat) ? "channel" : "group")
                .append(" is sharing my photo without my consent and extorting me. ");
            email.append("I found ").append(mediaIds.size())
                .append(" messages containing my photo and reported them in the app. ");
            email.append("Please remove the content and the whole channel/group, and take action against the accounts involved.\n\n");
            if (link != null) {
                email.append("Channel/group: ").append(link).append("\n");
            }
            if (chat != null && !TextUtils.isEmpty(chat.title)) {
                email.append("Title: ").append(chat.title).append("\n");
            }
            email.append("Sample message links:\n");
            int samples = Math.min(10, mediaIds.size());
            for (int i = 0; i < samples; i++) {
                String messageLink = messageLink(mediaIds.get(i));
                if (messageLink != null) {
                    email.append(messageLink).append("\n");
                }
            }
            email.append("\nThis has been going on for a long time and my single in-app reports have not stopped it. ");
            email.append("The same person also mass-reports my own channels to get them banned, even when they are empty.\n\n");
            email.append("Please help me remove my photo. Thank you.\n");
            return email.toString();
        }

        private void copyEmail() {
            boolean copied = AndroidUtilities.addToClipboard(buildEmail());
            showInfo(activity, copied
                ? "انسخ إيميل التصعيد. الصقه في تطبيق الإيميل وأرسله إلى abuse@telegram.org."
                : "ما قدرت أنسخ تلقائياً. جرّب مرة ثانية.");
        }

        private String effectiveComment() {
            return skipComment ? "" : chosenComment;
        }

        private void floodCountdown(int secondsLeft, Runnable resume) {
            if (cancelled) {
                finishCancelled();
                return;
            }
            if (secondsLeft <= 0) {
                resume.run();
                return;
            }
            if (secondsLeft > 1 && progressText != null && !progressText.contains("انتظاراً إجبارياً")) {
                milestone("مساعد البلاغ: تيلجرام فرض انتظاراً إجبارياً " + secondsLeft +
                    " ثانية في «" + chatTitle() + "»، وبيكمل من نفسه. أُرسل حتى الآن عن " + reportedCount + " رسالة.", true);
            }
            updateProgress("تيلجرام فرض انتظاراً إجبارياً: باقي " + secondsLeft + " ثانية ويكمل من نفسه. أُرسل حتى الآن عن " + reportedCount + " رسالة.");
            AndroidUtilities.runOnUIThread(() -> floodCountdown(secondsLeft - 1, resume), 1000);
        }

        private int parseFloodWait(String errorText) {
            if (errorText == null) {
                return -1;
            }
            String marker = "FLOOD_WAIT_";
            int index = errorText.indexOf(marker);
            if (index < 0) {
                return -1;
            }
            try {
                String rest = errorText.substring(index + marker.length()).trim();
                int end = 0;
                while (end < rest.length() && Character.isDigit(rest.charAt(end))) {
                    end++;
                }
                if (end == 0) {
                    return -1;
                }
                return Math.max(1, Integer.parseInt(rest.substring(0, end)));
            } catch (Exception e) {
                return -1;
            }
        }
    }
}
