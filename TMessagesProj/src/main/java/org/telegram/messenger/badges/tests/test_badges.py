"""Host JVM tests of production badge code; no network, Android runtime, or writes to other sources.

Run: python3 TMessagesProj/src/main/java/org/telegram/messenger/badges/tests/test_badges.py
Uses JAVA_HOME/PATH (or the local /tmp/opencode toolchain), GSON_JAR, and optionally ANDROID_JAR.
Tests live here to keep this phase's file ownership confined to the badge packages.
"""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[9]
JAVA = ROOT / "TMessagesProj/src/main/java"
BADGES = JAVA / "org/telegram/messenger/badges"
UI = JAVA / "org/telegram/ui/badges"


def tool(name):
    if os.environ.get("JAVA_HOME"):
        candidate = Path(os.environ["JAVA_HOME"]) / "bin" / name
        if candidate.is_file():
            return str(candidate)
    return shutil.which(name) or next((str(p) for p in Path("/tmp/opencode/toolchain").glob(f"jdk*/bin/{name}")), None)


def dependency(variable, pattern):
    value = os.environ.get(variable)
    return value or next((str(p) for p in Path("/tmp/opencode/toolchain").glob(pattern)), None)


JAVAC, JVM = tool("javac"), tool("java")
GSON = dependency("GSON_JAR", "android-sdk/cmdline-tools/*/lib/external/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar")
ANDROID = dependency("ANDROID_JAR", "android-sdk/platforms/*/android.jar")

STUBS = {
    "android/os/Looper.java": """package android.os;
        public class Looper {
            private static final Thread MAIN_THREAD=Thread.currentThread();
            private static final Looper MAIN=new Looper();
            public static Looper getMainLooper() { return MAIN; }
            public static Looper myLooper() { return Thread.currentThread()==MAIN_THREAD ? MAIN : null; }
        }""",
    "android/os/SystemClock.java": """package android.os;
        public class SystemClock { public static long elapsedRealtime() { return System.nanoTime()/1000000; } }""",
    "android/content/SharedPreferences.java": """package android.content;
        public interface SharedPreferences {
            long getLong(String key,long fallback); boolean getBoolean(String key,boolean fallback);
            Editor edit(); void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener);
            void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener);
            interface Editor { Editor clear(); Editor putLong(String key,long value);
                Editor putBoolean(String key,boolean value); void apply(); }
            interface OnSharedPreferenceChangeListener { void onSharedPreferenceChanged(SharedPreferences prefs,String key); }
        }""",
    "android/content/Context.java": """package android.content;
        import java.util.*; import java.util.concurrent.*;
        public class Context {
            public static final int MODE_PRIVATE=0; public int lastMode=-1;
            private final Map<String,SharedPreferences> stores=new ConcurrentHashMap<>();
            public SharedPreferences getSharedPreferences(String name,int mode) {
                lastMode=mode; return stores.computeIfAbsent(name,n->new Prefs());
            }
            public static class Prefs implements SharedPreferences {
                private final Map<String,Object> values=new ConcurrentHashMap<>();
                private final Set<OnSharedPreferenceChangeListener> listeners=new CopyOnWriteArraySet<>();
                public long getLong(String key,long fallback) { return (Long)values.getOrDefault(key,fallback); }
                public boolean getBoolean(String key,boolean fallback) { return (Boolean)values.getOrDefault(key,fallback); }
                public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { listeners.add(l); }
                public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { listeners.remove(l); }
                public Editor edit() { return new Editor() {
                    private boolean clear; private final Map<String,Object> next=new HashMap<>();
                    public Editor clear() { clear=true; return this; }
                    public Editor putLong(String key,long value) { next.put(key,value); return this; }
                    public Editor putBoolean(String key,boolean value) { next.put(key,value); return this; }
                    public void apply() { if(clear) values.clear(); values.putAll(next);
                        for(String key:next.keySet()) for(var l:listeners) l.onSharedPreferenceChanged(Prefs.this,key); }
                }; }
            }
        }""",
    "org/telegram/messenger/ApplicationLoader.java": """package org.telegram.messenger;
        public class ApplicationLoader { public static android.content.Context applicationContext=new android.content.Context(); }""",
    "org/telegram/messenger/AndroidUtilities.java": """package org.telegram.messenger;
        import java.util.concurrent.*;
        public class AndroidUtilities {
            private static final ConcurrentLinkedQueue<Runnable> queue=new ConcurrentLinkedQueue<>();
            public static void runOnUIThread(Runnable runnable) { queue.add(runnable); }
            public static void drain() { Runnable runnable; while((runnable=queue.poll())!=null) runnable.run(); }
            public static int dp(float value) { return (int)value; }
        }""",
    "org/telegram/messenger/UserConfig.java": """package org.telegram.messenger;
        public class UserConfig {
            public static final int MAX_ACCOUNT_COUNT=4; public static volatile int selectedAccount;
            private static final UserConfig[] accounts={new UserConfig(),new UserConfig(),new UserConfig(),new UserConfig()};
            public volatile long id; public boolean isClientActivated() { return id>0; }
            public long getClientUserId() { return id; }
            public static UserConfig getInstance(int account) { return accounts[account]; }
        }""",
    "org/telegram/messenger/NotificationCenter.java": """package org.telegram.messenger;
        import java.util.*;
        public class NotificationCenter {
            public static final int appDidLogout=1,activeAccountChanged=2;
            public interface NotificationCenterDelegate { void didReceivedNotification(int id,int account,Object... args); }
            private static final NotificationCenter GLOBAL=new NotificationCenter(-1);
            private static final NotificationCenter[] accounts={new NotificationCenter(0),new NotificationCenter(1),new NotificationCenter(2),new NotificationCenter(3)};
            private final int account; private final Map<Integer,Set<NotificationCenterDelegate>> observers=new HashMap<>();
            private NotificationCenter(int account) { this.account=account; }
            public static NotificationCenter getGlobalInstance() { return GLOBAL; }
            public static NotificationCenter getInstance(int account) { return accounts[account]; }
            public void addObserver(NotificationCenterDelegate delegate,int event) { observers.computeIfAbsent(event,n->new HashSet<>()).add(delegate); }
            public void removeObserver(NotificationCenterDelegate delegate,int event) { observers.getOrDefault(event,new HashSet<>()).remove(delegate); }
            public void fire(int event) { for(var delegate:new ArrayList<>(observers.getOrDefault(event,Set.of()))) delegate.didReceivedNotification(event,account); }
        }""",
}

HARNESS = r'''
package org.telegram.messenger.badges;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import javax.net.ssl.HttpsURLConnection;
import org.telegram.messenger.*;

public final class BadgeHostTest {
    static final String ITEM="{\"id\":\"supporter\",\"label\":\"Supporter\",\"color\":\"#16a34a\",\"awarded_by\":\"Yopgram team\",\"expires_at\":null}";
    static final String RESPONSE="{\"badges\":["+ITEM+"]}";
    static final String RECEIPT="{\"status\":\"received\",\"identity_verified\":false,\"message\":\"Unverified request only\"}";
    static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    static void check(boolean condition) { if(!condition) throw new AssertionError(); }
    interface Throwing { void run() throws Exception; }
    static void rejects(Throwing work) throws Exception {
        try { work.run(); } catch(IOException | IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid input was accepted");
    }
    static void waitFor(BooleanSupplier condition,long millis) throws Exception {
        long deadline=System.nanoTime()+millis*1000000;
        do { AndroidUtilities.drain(); if(condition.getAsBoolean()) return; Thread.sleep(2); }
        while(System.nanoTime()<deadline);
        throw new AssertionError("Timed out waiting for test callback");
    }
    static void latch(CountDownLatch latch) {
        try { latch.await(20,TimeUnit.SECONDS); } catch(InterruptedException expected) { Thread.currentThread().interrupt(); }
    }
    static final class Result<T> implements BadgesController.Callback<T> {
        T value; BadgeError error; boolean done;
        public void onResult(T value,BadgeError error) {
            check(android.os.Looper.myLooper()==android.os.Looper.getMainLooper());
            check(!done); check((value==null)!=(error==null)); this.value=value; this.error=error; done=true;
        }
        void await() throws Exception { waitFor(()->done,3000); }
    }
    static class Fake extends HttpsURLConnection {
        int status=200; byte[] body=bytes(RESPONSE); String type="application/json; charset=utf-8",encoding,declared;
        volatile boolean disconnected; final ByteArrayOutputStream sent=new ByteArrayOutputStream();
        Runnable outputHook=()->{},responseHook=()->{};
        Fake() throws Exception { super(new URL("https://badges.example")); }
        void url(URL url) { this.url=url; }
        public void disconnect() { disconnected=true; }
        public boolean usingProxy() { return false; }
        public void connect() {}
        public String getCipherSuite() { return "TLS_TEST"; }
        public Certificate[] getLocalCertificates() { return null; }
        public Certificate[] getServerCertificates() { return null; }
        public int getResponseCode() { responseHook.run(); return status; }
        public InputStream getInputStream() { return new ByteArrayInputStream(body); }
        public OutputStream getOutputStream() { outputHook.run(); return sent; }
        public String getContentType() { return type; }
        public String getContentEncoding() { return encoding; }
        public String getHeaderField(String name) { return name.equalsIgnoreCase("Content-Length") ? declared : null; }
    }
    static final BadgeHttpClient.Call CALL=new BadgeHttpClient.Call() {
        public void check() {} public void attach(HttpsURLConnection connection) {} public void beforeWrite() {}
    };
    static BadgeHttpClient client(Fake connection) {
        return new BadgeHttpClient("https://badges.example",url->{connection.url(url); return connection;});
    }
    static List<BadgeRequestOption> catalog() { return List.of(new BadgeRequestOption("supporter","Supporter")); }
    static void signIn() { UserConfig.getInstance(0).id=123456789; UserConfig.getInstance(1).id=222; UserConfig.selectedAccount=0; }

    static void codec() throws Exception {
        List<Badge> result=BadgeCodec.badges(bytes(RESPONSE),100);
        check(result.size()==1 && result.get(0).color.equals("#16A34A"));
        check(result.get(0).awardedBy.equals("Yopgram team") && result.get(0).expiresAt==null);
        check(Badge.class.getFields().length==5);
        try { result.clear(); throw new AssertionError(); } catch(UnsupportedOperationException expected) {}
        String extended=RESPONSE.replace("\"expires_at\":null", "\"expires_at\":null,\"is_public\":true,\"phone\":\"secret\",\"audit\":{\"token\":\"private\"}");
        check(BadgeCodec.badges(bytes(extended),100).get(0).label.equals("Supporter"));
        check(BadgeCodec.badges(bytes(RESPONSE.replace("null","100")),100).isEmpty());
        check(BadgeCodec.badges(bytes(RESPONSE.replace("null","101")),100).size()==1);
        String[] invalid={"", "null", "[]", "{badges:[]}", "{\"badges\":[],}", "{\"badges\":[]} {}",
            RESPONSE.replace("Supporter"," Supporter"),RESPONSE.replace("Supporter","a".repeat(65)),
            RESPONSE.replace("Supporter","\\u202eSpoof"),RESPONSE.replace("Supporter","\\ud800"),
            RESPONSE.replace("Supporter","\\u0000"),RESPONSE.replace("Supporter","\\u00a0text"),
            RESPONSE.replace("supporter","bad/route"),RESPONSE.replace("#16a34a","red"),
            RESPONSE.replace("\"Supporter\"","42"),RESPONSE.replace("null","1.5"),RESPONSE.replace("null","1e6"),
            RESPONSE.replace("null","\"999\""),RESPONSE.replace("null","9007199254740992"),
            RESPONSE.replace(",\"expires_at\":null",""),RESPONSE.replace("\"id\":","\"id\":\"a\",\"id\":"),
            "{\"badges\":["+ITEM+","+ITEM+"]}","{\"badges\":[],\"badges\":[]}",
            "{\"badges\":[],\"extra\":"+"[".repeat(10)+"0"+"]".repeat(10)+"}"};
        for(String body:invalid) rejects(()->BadgeCodec.badges(bytes(body),100));
        rejects(()->BadgeCodec.badges(new byte[]{(byte)0xc0,(byte)0x80},100));
        rejects(()->BadgeCodec.badges(bytes(" ".repeat(BadgeCodec.MAX_RESPONSE_BYTES+1)),100));
        String emoji="😀".repeat(64);
        check(BadgeCodec.badges(bytes(RESPONSE.replace("Supporter",emoji)),100).get(0).label.equals(emoji));
        rejects(()->BadgeCodec.badges(bytes(RESPONSE.replace("Supporter",emoji+"😀")),100));
        List<String> many=new ArrayList<>();
        for(int i=0;i<33;i++) many.add(ITEM.replace("\"supporter\"","\"badge"+i+"\""));
        rejects(()->BadgeCodec.badges(bytes("{\"badges\":["+String.join(",",many)+"]}"),100));
        check(BadgeCodec.receipt(bytes(RECEIPT))==BadgeRequestReceipt.RECEIVED_UNVERIFIED);
        for(String body:List.of(RECEIPT.replace("false","true"),RECEIPT.replace("received","pending"),"{}"))
            rejects(()->BadgeCodec.receipt(bytes(body)));
        check(new String(BadgeCodec.request(Badge.MAX_USER_ID,"supporter"),StandardCharsets.UTF_8)
            .equals("{\"telegram_user_id\":\"4503599627370495\",\"badge_id\":\"supporter\"}"));
        for(long id:new long[]{0,-1,Badge.MAX_USER_ID+1}) rejects(()->BadgeCodec.request(id,"supporter"));
    }

    static void transport() throws Exception {
        for(String origin:List.of("http://badges.example","https://user:password@badges.example","https://badges.example/v1",
                "https://badges.example?key=secret","https://badges.example#fragment","https://badges.example:444"))
            rejects(()->new BadgeHttpClient(origin));
        Fake good=new Fake(); client(good).lookup(123,CALL);
        check(good.getURL().getPath().equals("/v1/badges/123"));
        check(good.getConnectTimeout()==5000 && good.getReadTimeout()==5000 && !good.getInstanceFollowRedirects() && !good.getUseCaches());
        check(good.getRequestProperty("Authorization")==null && good.getRequestProperty("Cookie").isEmpty());
        check(good.disconnected && good.getRequestMethod().equals("GET"));
        for(int status:new int[]{301,302,303,307,308,204,401,404,429,500,503}) {
            Fake bad=new Fake(); bad.status=status; rejects(()->client(bad).lookup(123,CALL)); check(bad.disconnected);
        }
        for(String length:List.of("32769","9999999999","invalid","-1","0","1")) {
            Fake bad=new Fake(); bad.declared=length; rejects(()->client(bad).lookup(123,CALL));
        }
        Fake huge=new Fake(); huge.body=new byte[32769]; rejects(()->client(huge).lookup(123,CALL));
        Fake compressed=new Fake(); compressed.encoding="gzip"; rejects(()->client(compressed).lookup(123,CALL));
        Fake html=new Fake(); html.type="text/html"; rejects(()->client(html).lookup(123,CALL));
        Fake malformed=new Fake(); malformed.body=bytes("{\"badges\":true}"); rejects(()->client(malformed).lookup(123,CALL));
        Fake post=new Fake(); post.status=202; post.body=bytes(RECEIPT);
        check(client(post).request(123,"supporter",CALL)==BadgeRequestReceipt.RECEIVED_UNVERIFIED);
        check(post.getURL().getPath().equals("/v1/requests") && post.getRequestMethod().equals("POST"));
        check(post.sent.toString(StandardCharsets.UTF_8).equals("{\"telegram_user_id\":\"123\",\"badge_id\":\"supporter\"}"));
        CookieHandler previous=CookieHandler.getDefault();
        try { CookieHandler.setDefault(new CookieManager()); rejects(()->client(new Fake()).lookup(123,CALL)); }
        finally { CookieHandler.setDefault(previous); }
    }

    static void cache() throws Exception {
        AtomicLong clock=new AtomicLong(); BadgeCache cache=new BadgeCache(2,clock::get);
        List<Badge> badges=BadgeCodec.badges(bytes(RESPONSE),100);
        cache.put(0,1,10,badges); cache.put(0,1,11,badges);
        check(cache.get(0,1,10,100)!=null && cache.get(1,1,10,100)==null && cache.get(0,2,10,100)==null);
        cache.put(0,1,12,badges); check(cache.get(0,1,11,100)==null);
        clock.set(60000); check(cache.get(0,1,10,100)==null);
        cache.put(0,1,10,List.of()); clock.addAndGet(15000); check(cache.get(0,1,10,100)==null);
        long now=System.currentTimeMillis()/1000;
        cache.put(0,1,10,BadgeCodec.badges(bytes(RESPONSE.replace("null",Long.toString(now+1))),now));
        check(cache.get(0,1,10,now+1).isEmpty());
        cache.put(1,1,10,badges); cache.clearAccount(0);
        check(cache.get(0,1,10,now)==null && cache.get(1,1,10,now)!=null);
        cache.clear(); check(cache.get(1,1,10,now)==null);
    }

    static void preferences() throws Exception {
        signIn(); check(BadgePreferences.isBadgeDisplayEnabled(0));
        AtomicInteger observed=new AtomicInteger(); var subscription=BadgePreferences.observe(0,observed::incrementAndGet);
        BadgePreferences.setBadgeDisplayEnabled(0,false);
        check(!BadgePreferences.isBadgeDisplayEnabled(0) && BadgePreferences.isBadgeDisplayEnabled(1));
        check(observed.get()>0 && ApplicationLoader.applicationContext.lastMode==0);
        check(!BadgePreferences.isBadgeDisplayEnabled(0)); // Reread private storage, not an in-memory singleton flag.
        UserConfig.getInstance(0).id=987; check(BadgePreferences.isBadgeDisplayEnabled(0));
        BadgePreferences.setBadgeDisplayEnabled(0,false); UserConfig.getInstance(0).id=123456789;
        check(BadgePreferences.isBadgeDisplayEnabled(0)); // The old slot preference was replaced, not inherited.
        subscription.close(); int count=observed.get(); BadgePreferences.setBadgeDisplayEnabled(0,true); check(observed.get()==count);
        UserConfig.getInstance(0).id=0;
        try { BadgePreferences.setBadgeDisplayEnabled(0,false); throw new AssertionError(); } catch(IllegalStateException expected) {}
    }

    static void controller() throws Exception {
        signIn(); AtomicInteger opened=new AtomicInteger(); AtomicReference<Fake> last=new AtomicReference<>();
        BadgeHttpClient http=new BadgeHttpClient("https://badges.example",url->{
            try { Fake fake=new Fake(); fake.url(url); if(url.getPath().equals("/v1/requests")) { fake.status=202; fake.body=bytes(RECEIPT); }
                opened.incrementAndGet(); last.set(fake); return fake;
            } catch(Exception exception) { throw new IOException(exception); }
        });
        try(BadgesController controller=new BadgesController(http,catalog())) {
            var first=new Result<List<Badge>>(); controller.lookup(0,777,first); first.await(); check(first.value.size()==1);
            var cached=new Result<List<Badge>>(); controller.lookup(0,777,cached); cached.await(); check(opened.get()==1);
            BadgePreferences.setBadgeDisplayEnabled(0,false);
            var hidden=new Result<List<Badge>>(); controller.lookup(0,777,hidden); hidden.await();
            check(hidden.error==BadgeError.DISPLAY_DISABLED && opened.get()==1);
            BadgePreferences.setBadgeDisplayEnabled(0,true);
            var again=new Result<List<Badge>>(); controller.lookup(0,777,again); again.await(); check(opened.get()==2);
            var unknown=new Result<BadgeRequestReceipt>(); controller.submitRequestForCurrentAccount(0,"admin",unknown); unknown.await();
            check(unknown.error==BadgeError.INVALID_INPUT && opened.get()==2);
            UserConfig.selectedAccount=1;
            var other=new Result<BadgeRequestReceipt>(); controller.submitRequestForCurrentAccount(0,"supporter",other); other.await();
            check(other.error==BadgeError.ACCOUNT_CHANGED && opened.get()==2); UserConfig.selectedAccount=0;
            BadgePreferences.setBadgeDisplayEnabled(0,false); // Display preference does not suppress an explicit request.
            var request=new Result<BadgeRequestReceipt>(); controller.submitRequestForCurrentAccount(0,"supporter",request); request.await();
            check(request.value==BadgeRequestReceipt.RECEIVED_UNVERIFIED && opened.get()==3);
            check(last.get().sent.toString(StandardCharsets.UTF_8).contains("\"123456789\""));
            UserConfig.getInstance(0).id=0;
            var signedOut=new Result<BadgeRequestReceipt>(); controller.submitRequestForCurrentAccount(0,"supporter",signedOut); signedOut.await();
            check(signedOut.error==BadgeError.SIGN_IN_REQUIRED && opened.get()==3);
        }
    }

    static void races() throws Exception {
        signIn();
        Fake duringTls=new Fake(); duringTls.status=202; duringTls.body=bytes(RECEIPT);
        duringTls.outputHook=()->UserConfig.getInstance(0).id=999;
        try(BadgesController controller=new BadgesController(client(duringTls),catalog())) {
            var request=new Result<BadgeRequestReceipt>(); controller.submitRequestForCurrentAccount(0,"supporter",request); request.await();
            check(request.error==BadgeError.ACCOUNT_CHANGED && duringTls.sent.size()==0);
        }
        signIn(); Fake blocked=new Fake(); CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        blocked.responseHook=()->{entered.countDown(); latch(release);};
        try(BadgesController controller=new BadgesController(client(blocked),catalog())) {
            var callback=new Result<List<Badge>>(); var operation=controller.lookup(0,777,callback);
            check(entered.await(3,TimeUnit.SECONDS)); operation.cancel(); release.countDown();
            waitFor(()->blocked.disconnected,3000); AndroidUtilities.drain(); check(!callback.done);
        }
        signIn(); BadgePreferences.setBadgeDisplayEnabled(0,true);
        Fake hidden=new Fake(); CountDownLatch reading=new CountDownLatch(1),resume=new CountDownLatch(1);
        hidden.responseHook=()->{reading.countDown(); latch(resume);};
        try(BadgesController controller=new BadgesController(client(hidden),catalog())) {
            var callback=new Result<List<Badge>>(); controller.lookup(0,777,callback); check(reading.await(3,TimeUnit.SECONDS));
            BadgePreferences.setBadgeDisplayEnabled(0,false); resume.countDown(); callback.await();
            check(callback.error==BadgeError.DISPLAY_DISABLED);
        }
        signIn(); BadgePreferences.setBadgeDisplayEnabled(0,true);
        Fake logout=new Fake(); CountDownLatch started=new CountDownLatch(1),finish=new CountDownLatch(1);
        logout.responseHook=()->{started.countDown(); latch(finish);};
        try(BadgesController controller=new BadgesController(client(logout),catalog())) {
            var callback=new Result<List<Badge>>(); controller.lookup(0,777,callback); check(started.await(3,TimeUnit.SECONDS));
            UserConfig.getInstance(0).id=0; NotificationCenter.getInstance(0).fire(NotificationCenter.appDidLogout);
            finish.countDown(); callback.await(); check(callback.error==BadgeError.ACCOUNT_CHANGED);
        }
        signIn(); BadgePreferences.setBadgeDisplayEnabled(0,true);
        Fake deliveredLater=new Fake();
        try(BadgesController controller=new BadgesController(client(deliveredLater),catalog())) {
            var callback=new Result<List<Badge>>(); controller.lookup(0,777,callback);
            // Leave the UI callback queued until the network result is already complete.
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(!deliveredLater.disconnected && System.nanoTime()<until) Thread.sleep(2);
            check(deliveredLater.disconnected); UserConfig.getInstance(0).id=999;
            callback.await(); check(callback.error==BadgeError.ACCOUNT_CHANGED);
        }
    }

    static void boundedQueue() throws Exception {
        signIn(); CountDownLatch bothWorkers=new CountDownLatch(2),release=new CountDownLatch(1);
        AtomicInteger opened=new AtomicInteger();
        BadgeHttpClient http=new BadgeHttpClient("https://badges.example",url->{
            try { Fake fake=new Fake(); opened.incrementAndGet();
                fake.responseHook=()->{bothWorkers.countDown(); latch(release);}; return fake;
            } catch(Exception exception) { throw new IOException(exception); }
        });
        try(BadgesController controller=new BadgesController(http,catalog())) {
            var first=new Result<List<Badge>>(); controller.lookup(0,1,first);
            var second=new Result<List<Badge>>(); controller.lookup(0,2,second);
            check(bothWorkers.await(3,TimeUnit.SECONDS));
            var queuedRequest=new Result<BadgeRequestReceipt>(); controller.submitRequestForCurrentAccount(0,"supporter",queuedRequest);
            var duplicate=new Result<BadgeRequestReceipt>(); controller.submitRequestForCurrentAccount(0,"supporter",duplicate);
            duplicate.await(); check(duplicate.error==BadgeError.BUSY);
            for(int i=0;i<31;i++) controller.lookup(0,100+i,new Result<List<Badge>>());
            var overflow=new Result<List<Badge>>(); controller.lookup(0,999,overflow);
            overflow.await(); check(overflow.error==BadgeError.BUSY && opened.get()==2);
            UserConfig.selectedAccount=1; NotificationCenter.getGlobalInstance().fire(NotificationCenter.activeAccountChanged);
            queuedRequest.await(); check(queuedRequest.error==BadgeError.ACCOUNT_CHANGED && opened.get()==2);
        } finally { release.countDown(); }
    }

    static void deadline() throws Exception {
        signIn(); Fake blocked=new Fake(); CountDownLatch release=new CountDownLatch(1);
        blocked.responseHook=()->latch(release);
        try(BadgesController controller=new BadgesController(client(blocked),catalog())) {
            var callback=new Result<List<Badge>>(); long started=System.nanoTime(); controller.lookup(0,777,callback);
            waitFor(()->callback.done,17000); check(callback.error==BadgeError.TIMEOUT);
            check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)<16500);
            release.countDown();
        } finally { release.countDown(); }
    }

    public static void main(String[] args) throws Exception {
        // Initialize the fake main looper on the harness main thread.
        android.os.Looper.getMainLooper();
        switch(args[0]) {
            case "codec": codec(); break; case "transport": transport(); break; case "cache": cache(); break;
            case "preferences": preferences(); break; case "controller": controller(); break;
            case "races": races(); break; case "deadline": deadline(); break;
            case "queue": boundedQueue(); break;
            default: throw new AssertionError();
        }
    }
}
'''


@unittest.skipUnless(JAVAC and JVM and GSON, "JDK 17+ and Gson 2.11 are required")
class BadgeJvmTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temporary = tempfile.TemporaryDirectory(prefix="yopgram-badges-", dir="/tmp/opencode")
        cls.directory = Path(cls.temporary.name)
        sources = list(BADGES.glob("*.java"))
        for name, content in STUBS.items():
            path = cls.directory / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8")
            sources.append(path)
        harness = cls.directory / "BadgeHostTest.java"
        harness.write_text(HARNESS, encoding="utf-8")
        subprocess.run([JAVAC, "-encoding", "UTF-8", "-source", "17", "-target", "17", "-proc:none",
                        "-cp", GSON, "-d", str(cls.directory), *map(str, sources), str(harness)], check=True, timeout=60)

    @classmethod
    def tearDownClass(cls):
        cls.temporary.cleanup()

    def run_case(self, name):
        subprocess.run([JVM, "-ea", "-cp", os.pathsep.join([str(self.directory), GSON]),
                        "org.telegram.messenger.badges.BadgeHostTest", name], check=True, timeout=25)

    def test_strict_public_dto_codec(self): self.run_case("codec")
    def test_https_transport_limits_and_request_body(self): self.run_case("transport")
    def test_private_bounded_cache_and_expiry(self): self.run_case("cache")
    def test_identity_bound_private_display_preference(self): self.run_case("preferences")
    def test_display_gate_and_current_account_request(self): self.run_case("controller")
    def test_cancel_disable_logout_and_tls_account_change(self): self.run_case("races")
    def test_whole_call_deadline(self): self.run_case("deadline")
    def test_bounded_queue_and_queued_request_account_switch(self): self.run_case("queue")


@unittest.skipUnless(JAVAC and GSON and ANDROID, "JDK, Gson 2.11 and ANDROID_JAR are required")
class BadgeUiCompileTests(unittest.TestCase):
    def test_android_ui_and_client_compile(self):
        # Real Android platform API; only the surrounding Telegram app and ColorUtils are stubbed.
        # This checks types/signatures, not rendering or full-project dependency resolution.
        stubs = {name: content for name, content in STUBS.items()
                 if not name.startswith("android/") and not name.endswith("ApplicationLoader.java")}
        stubs.update({
            "org/telegram/messenger/ApplicationLoader.java": """package org.telegram.messenger;
                public class ApplicationLoader { public static android.content.Context applicationContext; }""",
            "org/telegram/messenger/LocaleController.java": """package org.telegram.messenger;
                public class LocaleController { public static boolean isRTL;
                    public static String getString(int id) { return "localized"; } }""",
            "org/telegram/messenger/R.java": """package org.telegram.messenger;
                public class R { public static class drawable { public static int ic_ab_back=1; }
                    public static class string { public static int Send=1,Cancel=2,Loading=3,OK=4; } }""",
            "org/telegram/ui/ActionBar/Theme.java": """package org.telegram.ui.ActionBar;
                public class Theme { public interface ResourcesProvider {}
                    public static int key_windowBackgroundWhite=1,key_windowBackgroundWhiteBlackText=2;
                    public static int getColor(int key,ResourcesProvider provider) { return 0; } }""",
            "org/telegram/ui/ActionBar/ActionBar.java": """package org.telegram.ui.ActionBar;
                public class ActionBar { public void setBackButtonImage(int id) {} public void setTitle(CharSequence title) {}
                    public void setAllowOverlayTitle(boolean allow) {} public void setActionBarMenuOnItemClick(ActionBarMenuOnItemClick listener) {}
                    public static class ActionBarMenuOnItemClick { public void onItemClick(int id) {} } }""",
            "org/telegram/ui/ActionBar/BaseFragment.java": """package org.telegram.ui.ActionBar;
                public class BaseFragment { protected int currentAccount; public android.view.View fragmentView;
                    protected ActionBar actionBar; public void setCurrentAccount(int account) { currentAccount=account; }
                    public boolean onFragmentCreate() { return true; } public void onFragmentDestroy() {} public void onResume() {}
                    public android.view.View createView(android.content.Context context) { return null; }
                    public Theme.ResourcesProvider getResourceProvider() { return null; }
                    public android.app.Activity getParentActivity() { return null; } public void finishFragment() {}
                    public android.app.Dialog showDialog(android.app.Dialog dialog,android.content.DialogInterface.OnDismissListener listener) { return dialog; }
                }""",
            "org/telegram/ui/ActionBar/AlertDialog.java": """package org.telegram.ui.ActionBar;
                public class AlertDialog extends android.app.Dialog {
                    public AlertDialog(android.content.Context context) { super(context); }
                    public static class Builder { public Builder(android.content.Context context,Theme.ResourcesProvider provider) {}
                        public Builder setTitle(CharSequence value) { return this; } public Builder setMessage(CharSequence value) { return this; }
                        public Builder setPositiveButton(CharSequence value,android.content.DialogInterface.OnClickListener listener) { return this; }
                        public Builder setNegativeButton(CharSequence value,android.content.DialogInterface.OnClickListener listener) { return this; }
                        public AlertDialog create() { return null; } }
                }""",
            "org/telegram/ui/Cells/TextCheckCell.java": """package org.telegram.ui.Cells;
                public class TextCheckCell extends android.widget.FrameLayout {
                    public TextCheckCell(android.content.Context context,org.telegram.ui.ActionBar.Theme.ResourcesProvider provider) { super(context); }
                    public void setTextAndValueAndCheck(String text,String value,boolean checked,boolean multiline,boolean divider) {}
                    public void setChecked(boolean checked) {}
                }""",
            "androidx/core/graphics/ColorUtils.java": """package androidx.core.graphics;
                public class ColorUtils { public static double calculateLuminance(int color) { return 0; } }""",
        })
        with tempfile.TemporaryDirectory(prefix="yopgram-badge-ui-", dir="/tmp/opencode") as directory:
            temporary = Path(directory)
            sources = list(BADGES.glob("*.java")) + list(UI.glob("*.java"))
            for name, content in stubs.items():
                path = temporary / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content, encoding="utf-8")
                sources.append(path)
            subprocess.run([JAVAC, "-encoding", "UTF-8", "-source", "17", "-target", "17", "-proc:none",
                            "-cp", os.pathsep.join([ANDROID, GSON]), "-d", directory, *map(str, sources)],
                           check=True, timeout=60)


if __name__ == "__main__":
    unittest.main(verbosity=2)
