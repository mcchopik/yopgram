import org.telegram.ui.ActionBar.BatteryThemeState;
import org.telegram.ui.Components.BlurPreset;

public final class YopgramRenderingTest {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    public static void main(String[] args) {
        for (String selected : new String[]{"Blue:99", "Night:12", "remote123:101", "AMOLED"}) {
            BatteryThemeState<String> state = new BatteryThemeState<>();
            check(!state.isActive());
            check(state.setActive(true, selected));
            check(!state.setActive(true, "AMOLED"));
            check(state.isActive());
            check(state.setActive(false, "AMOLED"));
            check(selected.equals(state.takeSelected()));
            check(state.takeSelected() == null);
            check(!state.setActive(false, "Blue"));
        }
        BatteryThemeState<String> state = new BatteryThemeState<>();
        state.setActive(true, "remote123");
        state.select("Night");
        state.setActive(false, "AMOLED");
        check("Night".equals(state.takeSelected()));
        state.select("Blue");
        state.setActive(true, "AMOLED");
        state.setActive(false, "AMOLED");
        check("AMOLED".equals(state.takeSelected()));

        check(BlurPreset.fromKey(null) == BlurPreset.CURRENT);
        check(BlurPreset.fromKey("unknown") == BlurPreset.CURRENT);
        float previous = -1;
        for (BlurPreset preset : BlurPreset.values()) {
            check(BlurPreset.fromKey(preset.key) == preset);
            check(!preset.allowsBlur(false));
            check(preset.allowsBlur(true) == (preset != BlurPreset.NONE));
            check(preset.radiusMultiplier > previous);
            previous = preset.radiusMultiplier;
        }
        check(BlurPreset.CURRENT.radiusMultiplier == 1f);
        check(!BlurPreset.BASIC.allowsLiquidGlass);
        check(BlurPreset.FULL.allowsLiquidGlass);
        System.out.println("Theme restoration and blur policy checks passed");
    }
}
