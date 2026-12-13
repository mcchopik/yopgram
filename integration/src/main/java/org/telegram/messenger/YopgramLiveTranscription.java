package org.telegram.messenger;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.exteragram.messenger.ExteraConfig;

import org.json.JSONObject;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Dictation.DictationTranscript;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;

/** Live text from the same PCM stream as the voice recording, using exteraGram's downloaded Vosk model.
 * The transcript merger comes from Telegram's live dictation implementation (13.4.4).
 */
public final class YopgramLiveTranscription {
    private static volatile Session current;
    private static WeakReference<ChatActivityEnterView> host = new WeakReference<>(null);
    private static TextView caption;

    private YopgramLiveTranscription() {}

    public static void begin(int account, int guid, int sampleRate) {
        finish();
        if (!YopgramConfig.isEnabled(YopgramConfig.Option.LIVE_TRANSCRIPTION)) return;
        String language = ExteraConfig.getRecognitionLanguage();
        if (language == null || "none".equals(language)) return;
        File model = new File(ApplicationLoader.applicationContext.getExternalFilesDir(null), "Vosk Models/" + language);
        if (!new File(model, "am/final.mdl").isFile()) return;
        Session session = new Session(guid, sampleRate, model);
        current = session;
        new Thread(session, "yopgram-live-transcription").start();
    }

    public static void offer(ByteBuffer buffer, int count, int sampleRate) {
        Session session = current;
        if (session == null || !session.running || count <= 0 || count > buffer.capacity() || sampleRate != session.sampleRate) return;
        ByteBuffer source = buffer.duplicate();
        source.position(0);
        source.limit(count);
        byte[] pcm = new byte[count];
        source.get(pcm);
        if (!session.audio.offer(pcm)) {
            // A recognizer falling behind cannot make the audio capture or encoder wait.
            session.running = false;
        }
    }

    public static void finish() {
        Session session = current;
        current = null;
        if (session != null) session.running = false;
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
        final int guid, sampleRate;
        final File model;
        final ArrayBlockingQueue<byte[]> audio = new ArrayBlockingQueue<>(96);
        volatile boolean running = true;

        Session(int guid, int sampleRate, File model) {
            this.guid = guid;
            this.sampleRate = sampleRate;
            this.model = model;
        }

        @Override public void run() {
            DictationTranscript transcript = new DictationTranscript();
            transcript.beginSession(guid);
            try (Model loaded = new Model(model.getAbsolutePath()); Recognizer recognizer = new Recognizer(loaded, sampleRate)) {
                long lastUpdate = 0;
                while (running || !audio.isEmpty()) {
                    byte[] pcm = audio.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (pcm == null) continue;
                    boolean complete = recognizer.acceptWaveForm(pcm, pcm.length);
                    long now = android.os.SystemClock.uptimeMillis();
                    if (complete || now - lastUpdate >= 150) {
                        JSONObject result = new JSONObject(complete ? recognizer.getResult() : recognizer.getPartialResult());
                        if (complete) transcript.onSegment(guid, result.optString("text"));
                        else transcript.onPartial(guid, result.optString("partial"));
                        show(this, transcript.text());
                        lastUpdate = now;
                    }
                }
            } catch (Exception error) {
                FileLog.e(error);
            } finally {
                running = false;
                audio.clear();
                AndroidUtilities.runOnUIThread(() -> {
                    if (current == this) unbind(host.get());
                });
            }
        }
    }
}
