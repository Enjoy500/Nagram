package tw.nekomimi.nekogram.helpers;

import android.app.Activity;
import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.EditText;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.Collections;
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

        private final ArrayList<Integer> selectedIds = new ArrayList<>();
        private String chosenComment = COMMENT_TEMPLATES[0];
        private boolean skipComment;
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
            builder.setTitle("لقيت " + mediaIds.size() + " رسالة وسائط — اختر وش تبلّغ عنه");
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
                // mediaIds are collected newest-first, so the first entries are the latest.
                selectedIds.addAll(mediaIds.subList(0, count));
            }
            showPreview(random);
        }

        private void showPreview(boolean random) {
            int requests = (selectedIds.size() + BATCH_SIZE - 1) / BATCH_SIZE;
            StringBuilder preview = new StringBuilder();
            preview.append("بينرسل بلاغ رسمي عن ").append(selectedIds.size())
                .append(random ? " رسالة مختارة عشوائياً" : " رسالة من الأحدث")
                .append("، على ").append(requests).append(" طلب بلاغ (كل طلب حتى ")
                .append(BATCH_SIZE).append(" رسالة).\n\n");
            preview.append("كل رسالة تنبلّغ مرة وحدة بس عشان ما تضيع البلاغات، وبتختار سبب البلاغ من قائمة تيلجرام الرسمية. ");
            preview.append("الدفعات تنرسل ورا بعض بدون انتظار من عندنا؛ التوقف الوحيد إذا تيلجرام نفسه فرض فترة انتظار، وبعدها يكمل من نفسه.\n\n");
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
            builder.setPositiveButton("إرسال البلاغات", (dialog, which) -> {
                cancelled = false;
                nextBatchIndex = 0;
                reportedCount = 0;
                failedBatches = 0;
                chosenOption = null;
                showProgress("جاري إرسال البلاغات…");
                sendNextBatch(new byte[0], "");
            });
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

        private ArrayList<Integer> currentBatch() {
            int from = nextBatchIndex * BATCH_SIZE;
            int to = Math.min(from + BATCH_SIZE, selectedIds.size());
            if (from >= to) {
                return null;
            }
            return new ArrayList<>(selectedIds.subList(from, to));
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
                        floodCountdown(wait, () -> sendNextBatch(option, comment));
                        return;
                    }
                    failedBatches++;
                    nextBatchIndex++;
                    updateProgress("دفعة فشلت (" + error.text + ")، أكمل الباقي…");
                    sendNextBatch(chosenOption, effectiveComment());
                    return;
                }
                if (response instanceof TLRPC.TL_reportResultChooseOption) {
                    TLRPC.TL_reportResultChooseOption choose = (TLRPC.TL_reportResultChooseOption) response;
                    showOptionPicker(choose);
                } else if (response instanceof TLRPC.TL_reportResultAddComment) {
                    TLRPC.TL_reportResultAddComment addComment = (TLRPC.TL_reportResultAddComment) response;
                    chosenOption = addComment.option;
                    if (skipComment && !addComment.optional) {
                        // Telegram requires a comment here, so the chosen template fills it.
                        skipComment = false;
                    }
                    sendNextBatch(chosenOption, effectiveComment());
                } else if (response instanceof TLRPC.TL_reportResultReported) {
                    if (chosenOption == null) {
                        chosenOption = option;
                    }
                    reportedCount += batch.size();
                    nextBatchIndex++;
                    updateProgress("أُرسل بلاغ عن " + reportedCount + " من " + selectedIds.size() + " رسالة…");
                    sendNextBatch(chosenOption, effectiveComment());
                } else {
                    failedBatches++;
                    nextBatchIndex++;
                    sendNextBatch(chosenOption, effectiveComment());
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
                sendNextBatch(chosenOption, effectiveComment());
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
