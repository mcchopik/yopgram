import org.telegram.ui.Components.SnowDrift;

public final class YopgramSnowTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static float volume(SnowDrift snow, float width) {
        float result = 0;
        for (int i = 0; i < 1000; i++) result += snow.height((i + .5f) / 1000);
        return result * width / 1000;
    }

    public static void main(String[] args) {
        SnowDrift snow = new SnowDrift();
        check(snow.height(.5f) == 0, "Starts empty");
        snow.land(.5f, 100, 360);
        check(snow.height(.5f) == 0, "Landing does not jump the visible surface");
        snow.step(1f / 60);
        float firstFrame = snow.height(.5f);
        check(firstFrame > 0 && firstFrame < .3f, "Landing eases into the surface");
        for (int i = 0; i < 300; i++) snow.step(1f / 60);
        check(snow.height(.5f) > firstFrame, "Snow finishes settling");
        check(snow.height(.5f) > snow.height(.1f), "Landings create local mounds");
        check(Math.abs(volume(snow, 360) - 100) < 2, "Settling conserves volume");

        snow.clear();
        for (int i = 0; i <= 100; i++) snow.land(i / 100f, 30, 360);
        for (int i = 0; i < 300; i++) snow.step(1f / 60);
        float before = snow.height(.5f);
        float distant = snow.height(.1f);
        float removed = snow.sweep(160, 200, 16, .85f, 360);
        check(removed > 0, "A finger displaces snow");
        for (int i = 0; i < 120; i++) snow.step(1f / 60);
        check(snow.height(.5f) < before * .3f, "A finger leaves a lasting furrow");
        check(Math.abs(snow.height(.1f) - distant) < .1f, "Distant snow stays in place");
        check(snow.height(.39f) > snow.height(.5f), "A furrow has rounded edges");

        for (int i = 0; i < 5000; i++) snow.land(.5f, 100, 360);
        for (int i = 0; i < 300; i++) snow.step(1f / 60);
        check(snow.height(.5f) <= 44, "Snowbank has a height limit");
        snow.clear();
        check(volume(snow, 360) == 0, "Clear removes the entire snowbank immediately");
        System.out.println("Snow settling, volume, touch furrows and clearing passed");
    }
}
