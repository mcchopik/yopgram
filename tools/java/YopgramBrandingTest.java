import org.telegram.messenger.YopgramBranding;

public final class YopgramBrandingTest {
    private static void check(String input, String expected) {
        String actual = YopgramBranding.replace(input);
        if (!java.util.Objects.equals(actual, expected)) {
            throw new AssertionError(input + " -> " + actual + "; expected " + expected);
        }
    }

    public static void main(String[] args) {
        check(null, null);
        check("Telegram", "Yopgram");
        check("TELEGRAM Premium", "Yopgram Premium");
        check("Open Telegram.", "Open Yopgram.");
        check("Telegram: %1$s", "Yopgram: %1$s");
        check("Телеграме и Телеграм", "Yopgram и Yopgram");
        check("لتيليجرام", "لYopgram");
        check("텔레그램에서", "Yopgram에서");
        check("https://telegram.org/faq", "https://telegram.org/faq");
        check("https://t.me/Telegram", "https://t.me/Telegram");
        check("telegram.org and desktop.telegram.org", "telegram.org and desktop.telegram.org");
        check("@Telegram and org.telegram.messenger", "@Telegram and org.telegram.messenger");
        check("<a href=\"https://telegram.org\">Telegram</a>", "<a href=\"https://telegram.org\">Yopgram</a>");
        check("Telegram %1$s %2$d", "Yopgram %1$s %2$d");
        check("Telegrammatic", "Telegrammatic");
    }
}
