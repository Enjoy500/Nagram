package tw.nekomimi.nekogram.helpers;

import android.app.Activity;
import android.content.Context;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * SaudiGram «مساعد البلاغ» (report assistant).
 *
 * Scans the currently open channel/group history, collects distinct media
 * message ids, and submits official messages.report requests for those
 * distinct messages in batches. The official server-driven option flow is
 * honoured: the user picks the report category once from the options the
 * server returns, then the chosen option is reused for the remaining
 * batches. Flood waits are respected (pause + resume), never evaded.
 * Also generates a ready-to-copy escalation email for abuse@telegram.org.
 */
public class ReportAssistant {

    private static final int MAX_IDS = 1000;
    private static final int PAGE_SIZE = 100;
    private static final int BATCH_SIZE = 50;
    private static final long BATCH_DELAY_MS = 1500;

    private static final String COMMENT =
        "Extortion: this channel/group is blackmailing me and sharing my photo " +
        "without my consent in many messages. Please remove the content and " +
        "the whole channel/group.";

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
        new Session(fragment, activity, dialogId).confirmScan();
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
        private AlertDialog progressDialog;

        private byte[] chosenOption;
        private int nextBatchIndex;
        private int reportedCount;
        private int failedBatches;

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

        void confirmScan() {
            TLRPC.Chat chat = chat();
            String title = chat != null && chat.title != null ? chat.title : "هذه المحادثة";
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("مساعد البلاغ");
            builder.setMessage(
                "بيفحص سجل «" + title + "» ويجمع الرسائل اللي فيها وسائط (حتى " + MAX_IDS + " رسالة)، " +
                "ثم يعرض لك العدد قبل إرسال أي بلاغ.\n\n" +
                "البلاغات رسمية من حسابك، كل رسالة مرة وحدة، وباحترام فترات انتظار تيلجرام."
            );
            builder.setPositiveButton("ابدأ الفحص", (dialog, which) -> {
                showProgress("جاري فحص الرسائل…");
                scanPage(0);
            });
            builder.setNegativeButton("إلغاء", null);
            builder.create().show();
        }

        private void showProgress(String message) {
            dismissProgress();
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("مساعد البلاغ");
            builder.setMessage(message);
            builder.setNegativeButton("إيقاف", (dialog, which) -> cancelled = true);
            progressDialog = builder.create();
            progressDialog.setCanceledOnTouchOutside(false);
            progressDialog.show();
        }

        private void updateProgress(String message) {
            AndroidUtilities.runOnUIThread(() -> {
                if (progressDialog != null && progressDialog.isShowing()) {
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
                        updateProgress("تيلجرام طلب الانتظار " + wait + " ثانية… بيكمل الفحص من نفسه.");
                        AndroidUtilities.runOnUIThread(() -> scanPage(offsetId), wait * 1000L);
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

        private void confirmReport() {
            if (mediaIds.isEmpty()) {
                showInfo(activity, "فحصت " + scannedMessages + " رسالة وما لقيت رسائل وسائط. إذا الصورة منشورة كرسالة نصية أو ملصق، بلّغ عنها يدوياً بالضغط عليها.");
                return;
            }
            StringBuilder preview = new StringBuilder();
            preview.append("لقيت ").append(mediaIds.size()).append(" رسالة وسائط من أصل ")
                .append(scannedMessages).append(" رسالة مفحوصة.\n\n");
            int samples = Math.min(3, mediaIds.size());
            for (int i = 0; i < samples; i++) {
                String link = messageLink(mediaIds.get(i));
                if (link != null) {
                    preview.append(link).append("\n");
                }
            }
            preview.append("\nبيُرسل بلاغ رسمي عن كل رسالة على دفعات، وبتختار تصنيف البلاغ مرة وحدة من خيارات تيلجرام الرسمية.");
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("مساعد البلاغ");
            builder.setMessage(preview.toString());
            builder.setPositiveButton("إرسال البلاغات", (dialog, which) -> {
                cancelled = false;
                nextBatchIndex = 0;
                reportedCount = 0;
                failedBatches = 0;
                chosenOption = null;
                showProgress("جاري إرسال البلاغات…");
                sendNextBatch(new byte[0], "");
            });
            builder.setNeutralButton("نسخ إيميل التصعيد", (dialog, which) -> copyEmail());
            builder.setNegativeButton("إلغاء", null);
            builder.create().show();
        }

        private ArrayList<Integer> currentBatch() {
            int from = nextBatchIndex * BATCH_SIZE;
            int to = Math.min(from + BATCH_SIZE, mediaIds.size());
            if (from >= to) {
                return null;
            }
            return new ArrayList<>(mediaIds.subList(from, to));
        }

        private void sendNextBatch(byte[] option, String comment) {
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
            req.option = option == null ? new byte[0] : option;
            req.message = comment == null ? "" : comment;
            connectionsManager.sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (cancelled) {
                    finishCancelled();
                    return;
                }
                if (error != null) {
                    int wait = parseFloodWait(error.text);
                    if (wait > 0) {
                        updateProgress("تيلجرام طلب الانتظار " + wait + " ثانية… بتكمل البلاغات من نفسها. أُرسل حتى الآن عن " + reportedCount + " رسالة.");
                        AndroidUtilities.runOnUIThread(() -> sendNextBatch(option, comment), wait * 1000L);
                        return;
                    }
                    failedBatches++;
                    nextBatchIndex++;
                    updateProgress("دفعة فشلت (" + error.text + ")، أكمل الباقي…");
                    AndroidUtilities.runOnUIThread(() -> sendNextBatch(chosenOption, COMMENT), BATCH_DELAY_MS);
                    return;
                }
                if (response instanceof TLRPC.TL_reportResultChooseOption) {
                    TLRPC.TL_reportResultChooseOption choose = (TLRPC.TL_reportResultChooseOption) response;
                    showOptionPicker(choose);
                } else if (response instanceof TLRPC.TL_reportResultAddComment) {
                    TLRPC.TL_reportResultAddComment addComment = (TLRPC.TL_reportResultAddComment) response;
                    chosenOption = addComment.option;
                    sendNextBatch(chosenOption, COMMENT);
                } else if (response instanceof TLRPC.TL_reportResultReported) {
                    if (chosenOption == null) {
                        chosenOption = option;
                    }
                    reportedCount += batch.size();
                    nextBatchIndex++;
                    updateProgress("أُرسل بلاغ عن " + reportedCount + " من " + mediaIds.size() + " رسالة…");
                    AndroidUtilities.runOnUIThread(() -> sendNextBatch(chosenOption, COMMENT), BATCH_DELAY_MS);
                } else {
                    failedBatches++;
                    nextBatchIndex++;
                    AndroidUtilities.runOnUIThread(() -> sendNextBatch(chosenOption, COMMENT), BATCH_DELAY_MS);
                }
            }));
        }

        private void showOptionPicker(TLRPC.TL_reportResultChooseOption choose) {
            dismissProgress();
            if (choose.options == null || choose.options.isEmpty()) {
                showInfo(activity, "تيلجرام ما أعطى خيارات تصنيف. جرّب البلاغ اليدوي عن رسالة وحدة أولاً.");
                return;
            }
            CharSequence[] items = new CharSequence[choose.options.size()];
            for (int i = 0; i < choose.options.size(); i++) {
                items[i] = choose.options.get(i).text;
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle(TextUtils.isEmpty(choose.title) ? "اختر تصنيف البلاغ" : choose.title);
            builder.setItems(items, (dialog, which) -> {
                TLRPC.TL_messageReportOption picked = choose.options.get(which);
                chosenOption = picked.option;
                cancelled = false;
                showProgress("جاري إرسال البلاغات… أُرسل حتى الآن عن " + reportedCount + " رسالة.");
                sendNextBatch(chosenOption, COMMENT);
            });
            builder.setNegativeButton("إيقاف", (dialog, which) -> cancelled = true);
            builder.create().show();
        }

        private void finishReporting() {
            dismissProgress();
            String message = "خلصت: أُرسل بلاغ رسمي عن " + reportedCount + " رسالة" +
                (failedBatches > 0 ? "، وفشلت " + failedBatches + " دفعة" : "") +
                ".\n\nالخطوة الأقوى الحين: انسخ إيميل التصعيد وأرسله إلى abuse@telegram.org، لأنه يطلب حذف القناة كاملة.";
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("مساعد البلاغ");
            builder.setMessage(message);
            builder.setPositiveButton("نسخ إيميل التصعيد", (dialog, which) -> copyEmail());
            builder.setNegativeButton("تمام", null);
            builder.create().show();
        }

        private void finishCancelled() {
            dismissProgress();
            showInfo(activity, "توقف المساعد. اللي أُرسل قبل الإيقاف: بلاغ عن " + reportedCount + " رسالة.");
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
