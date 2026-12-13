package org.telegram.messenger;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Dictation.DictationAsr;
import org.telegram.ui.Dictation.DictationAudio;
import org.telegram.ui.Dictation.DictationRecognizer;
import org.telegram.ui.VoiceLive.VoiceLiveResampler;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;

/** Live text from the same PCM stream as the voice recording, using Telegram's tinyasr pipeline.
 * The recorder remains the only microphone owner; the PCM is resampled to 16 kHz and fed to the
 * same model/session path used by Telegram's dictation implementation.
 */
public final class YopgramLiveTranscription {
    private static volatile Session current;
    private static WeakReference<ChatActivityEnterView> host = new WeakReference<>(null);
    private static TextView caption;

    private YopgramLiveTranscription() {}

    public static void begin(int account, int guid, int sampleRate) {
        finish();
        if (!YopgramConfig.isEnabled(YopgramConfig.Option.LIVE_TRANSCRIPTION)) return;
        Session session = new Session(account, guid, sampleRate);
        current = session;
        new Thread(session, "yopgram-live-transcription").start();
    }

    public static void offer(ByteBuffer buffer, int count, int sampleRate) {
        Session session = current;
        if (session == null || !session.running || buffer == null || count <= 0 || count > buffer.capacity()) return;
        session.push(buffer, count, sampleRate);
    }

    public static void finish() {
        Session session = current;
        current = null;
        if (session != null) session.finishRecognition();
    }

    public static void bind(ChatActivityEnterView view, int guid) {
        unbind(host.get());
        Session session = current;
        if (session == null || session.guid != guid) return;
        host = new WeakReference<>(view);
        caption = new TextView(view.getContext());
        caption.setTextSize(15);
        caption.setTextColor(Color.WHITE);
        caption.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
        caption.setMaxLines(4);
        caption.setBackground(org.telegram.ui.ActionBar.Theme.createRoundRectDrawable(AndroidUtilities.dp(16), 0xe6222831));
        caption.setText(LocaleController.getString(R.string.YopgramLiveTranscription));
        view.addView(caption, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.BOTTOM, 12, 0, 12, 64));
        caption.setAlpha(0f);
        caption.animate().alpha(1f).setDuration(180).start();
    }

    public static void unbind(ChatActivityEnterView view) {
        if (view != host.get()) return;
        if (caption != null) AndroidUtilities.removeFromParent(caption);
        caption = null;
        host.clear();
    }

    private static void show(Session session, String text) {
        AndroidUtilities.runOnUIThread(() -> {
            if (current != session || caption == null || text.isEmpty()) return;
            caption.setText(text);
            caption.setVisibility(View.VISIBLE);
        });
    }

    private static final class Session implements Runnable {
        final int account, guid, sampleRate;
        final DictationAudio audio = DictationAudio.external();
        final VoiceLiveResampler resampler = new VoiceLiveResampler();
        volatile boolean running = true;
        volatile boolean finishing;
        private DictationRecognizer recognizer;

        Session(int account, int guid, int sampleRate) {
            this.account = account;
            this.guid = guid;
            this.sampleRate = sampleRate;
        }

        void push(ByteBuffer buffer, int count, int inputRate) {
            if (!running || inputRate <= 0) return;
            try {
                int bytes = resampler.process(buffer, count, inputRate);
                if (bytes > 0) {
                    audio.push(resampler.output(), bytes);
                }
            } catch (Throwable error) {
                running = false;
                FileLog.e("Yopgram live transcription audio", error);
            }
        }

        void finishRecognition() {
            finishing = true;
            DictationRecognizer r = recognizer;
            if (r != null) {
                r.stop();
            } else {
                running = false;
            }
        }

        @Override public void run() {
            try {
                boolean supported = false;
                for (int attempt = 0; attempt < 20 && running; attempt++) {
                    if (DictationAsr.isSupported()) {
                        supported = true;
                        break;
                    }
                    Thread.sleep(500);
                }
                if (!supported) {
                    FileLog.d("Yopgram live transcription: Telegram speech models are unavailable");
                    return;
                }
                recognizer = new DictationRecognizer(ApplicationLoader.applicationContext, account, 0, false,
                        new DictationRecognizer.Listener() {
                            @Override public void onLevel(float level) {}
                            @Override public void onText(String full) { show(Session.this, full); }
                            @Override public void onText(String full, int stable) { show(Session.this, full); }
                            @Override public void onStopped(String full, String error) {
                                if (full != null && !full.trim().isEmpty()) show(Session.this, full.trim());
                                finishing = false;
                                running = false;
                            }
                        });
                recognizer.useExternalAudio(audio);
                recognizer.start();
                while (running || finishing) {
                    Thread.sleep(250);
                }
            } catch (InterruptedException ignore) {
                Thread.currentThread().interrupt();
            } catch (Throwable error) {
                FileLog.e("Yopgram live transcription", error);
            } finally {
                running = false;
                if (recognizer != null) recognizer.cancel();
                audio.stop();
                AndroidUtilities.runOnUIThread(() -> {
                    if (current == this) unbind(host.get());
                });
            }
        }
    }
}
