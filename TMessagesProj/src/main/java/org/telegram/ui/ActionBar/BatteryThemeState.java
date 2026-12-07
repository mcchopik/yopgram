package org.telegram.ui.ActionBar;

/** Keeps the selected theme separate from a temporary Battery Saver override. */
public final class BatteryThemeState<T> {
    private boolean active;
    private T selected;

    public boolean isActive() {
        return active;
    }

    public boolean setActive(boolean enabled, T current) {
        if (active == enabled) {
            return false;
        }
        if (enabled) {
            selected = current;
        }
        active = enabled;
        return true;
    }

    public void select(T theme) {
        if (active) {
            selected = theme;
        }
    }

    public T takeSelected() {
        T result = selected;
        selected = null;
        return result;
    }
}
