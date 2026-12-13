"""Long recording integration for the legacy camera and the session camera."""


def prepare_recording(java, replace):
    messenger = java + 'org/telegram/messenger/'
    ui = java + 'org/telegram/ui/'
    rounds = 'org.telegram.utils.recorder.round.YopgramRounds'
    path = java + 'com/exteragram/messenger/utils/system/SystemUtils.java'
    replace(path, 'public static long getRoundVideoMaxDurationMs() {', f'''public static long getRoundVideoMaxDurationMs() {{
        return {rounds}.enabled() ? 300_000L : getRoundVideoPartDurationMs();
    }}

    public static long getRoundVideoPartDurationMs() {{''')
    path = ui + 'Components/InstantCameraView.java'
    for method in ('private void didWriteData(File file, long availableSize, boolean last) {',
                   'private void sendMediaBeforeDone(SendOptions sendOptions) {'):
        replace(path, method, method + f'\n        if ({rounds}.enabled()) return;')
    replace(path, 'final VideoEditedInfo info = videoEditedInfo;\n            if (send == ENCODER_SEND_SEND)',
            f'''if ({rounds}.enabled()) {{
                if (videoEditedInfo.estimatedDuration <= 0) videoEditedInfo.estimatedDuration = recordedTime;
                videoEditedInfo.estimatedSize = videoFile.length();
            }}
            final VideoEditedInfo info = videoEditedInfo;
            if (send == ENCODER_SEND_SEND)''')
    path = ui + 'Components/InstantCameraView2.java'
    replace(path, 'upload = new TelegramRoundVideoUpload(currentAccount, secretChat);',
            f'upload = {rounds}.enabled() ? null : new TelegramRoundVideoUpload(currentAccount, secretChat);')
    replace(path, '.setOutputListener(upload)', '.setOutputListener(upload != null ? upload : new RoundVideoSession.OutputListener() {})')
    path = ui + 'ChatActivity.java'
    replace(path, 'import org.telegram.messenger.Utilities;', f'import org.telegram.messenger.Utilities;\nimport {rounds};')
    anchor = 'fillEditingMediaWithCaption(photoEntry.caption, photoEntry.entities);'
    replace(path, anchor, '''if (videoEditedInfo != null && videoEditedInfo.roundVideo && !videoEditedInfo.notReadyYet
                && YopgramRounds.enabled() && photoEntry.isVideo && photoEntry.path != null && editingMessageObject == null) {
            final long target = dialog_id;
            final int account = currentAccount;
            final var reply = replyingMessageObject;
            final var thread = getThreadMessage();
            final var quote = replyingQuote;
            final var arguments = getMessageChatSendParams();
            final var suggestion = getSendMessageSuggestionParams();
            final long peer = getSendMonoForumPeerId();
            final var instance = getAccountInstance();
            final String original = photoEntry.path;
            YopgramRounds.prepare(original, videoEditedInfo, parts -> {
                if (parts == null) {
                    android.widget.Toast.makeText(org.telegram.messenger.ApplicationLoader.applicationContext,
                            LocaleController.getString(R.string.YopgramRoundError), android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                if (isFinished || target != dialog_id || currentAccount != account) {
                    YopgramRounds.discard(parts, original);
                    return;
                }
                AlertsCreator.ensurePaidMessageConfirmation(account, target, parts.size(), price -> {
                    for (int i = 0; i < parts.size(); ++i) {
                        VideoEditedInfo part = parts.get(i);
                        SendMessagesHelper.prepareSendingVideo(instance, part.originalPath, part, null, null,
                                target, reply, thread, null, quote, null, photoEntry.ttl, null, notify, scheduleDate,
                                scheduleRepeatPeriod, false, false, null, arguments, i == 0 ? photoEntry.effectId : 0,
                                price, peer, suggestion);
                    }
                    if (parts.get(0) != videoEditedInfo) new File(original).delete();
                    if (!isFinished && target == dialog_id && reply == replyingMessageObject) afterMessageSend();
                }, parts.size() == 1 ? stars : 0L);
            });
            return;
        }
        ''' + anchor)
    path = messenger + 'SendMessagesHelper.java'
    replace(path, 'new Thread(() -> {\n            final VideoEditedInfo videoEditedInfo = info != null ? info : createCompressionSettings(videoPath, 0);',
            '''Runnable prepareVideo = () -> {
            final VideoEditedInfo videoEditedInfo = info != null ? info : createCompressionSettings(videoPath, 0);''')
    replace(path, '}).start();\n    }\n\n    public static class SendMessageParams {', '''};
        if (info != null && info.roundVideo && !info.notReadyYet) {
            mediaSendQueue.postRunnable(prepareVideo);
        } else {
            new Thread(prepareVideo).start();
        }
    }

    public static class SendMessageParams {''')
    path = messenger + 'NotificationsController.java'
    replace(path, 'public void processNewMessages(', 'private final YopgramSpamFilter yopgramSpam = new YopgramSpamFilter();\n\n    public void processNewMessages(')
    replace(path, 'if (messageObject.messageOwner != null && (messageObject.isImportedForward() ||',
            'if (yopgramSpam.skip(currentAccount, messageObject)) continue;\n                if (messageObject.messageOwner != null && (messageObject.isImportedForward() ||')
