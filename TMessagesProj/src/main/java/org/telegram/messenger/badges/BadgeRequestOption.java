package org.telegram.messenger.badges;

/** A public, integrator-supplied catalog entry. The current Worker has no catalog endpoint. */
public final class BadgeRequestOption {
    public final String id;
    public final String label;

    public BadgeRequestOption(String id, String label) {
        if (!Badge.isValidId(id) || !Badge.isSafeText(label)) {
            throw new IllegalArgumentException("Invalid requestable badge");
        }
        this.id = id;
        this.label = label;
    }
}
