package org.telegram.messenger.badges;

import java.util.List;

/** Every viewer, including the profile owner, uses the same live service awards. */
public final class BadgeMembership {
    public enum Status { NONE, MEMBER, CREATOR }
    private BadgeMembership() { }

    public static Status evaluate(long signedInOwner, long target, List<Badge> badges, long now) {
        if (!Badge.isValidUserId(signedInOwner) || !Badge.isValidUserId(target)) return Status.NONE;
        Status status = Status.NONE;
        for (Badge badge : badges) {
            if (badge.isExpired(now)) continue;
            if ("creator".equals(badge.id)) return Status.CREATOR;
            if ("yopgram".equals(badge.id)) status = Status.MEMBER;
        }
        return status;
    }
}
