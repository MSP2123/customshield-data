package com.mark.customshield;

import java.util.UUID;

/** Owner of the shield currently being submitted for rendering (render thread). */
public final class ShieldContext {
    public static UUID current;
    private ShieldContext() {}
}
