package com.sereneworldgen;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import java.util.concurrent.atomic.AtomicBoolean;

/** Ensures Minecraft's static registries are bootstrapped once per test JVM (inside ModDevGradle unitTest FML). */
public final class TestMinecraftBootstrap {
    private static final AtomicBoolean BOOTSTRAPPED = new AtomicBoolean(false);

    private TestMinecraftBootstrap() {}

    public static void ensureBootstrapped() {
        if (BOOTSTRAPPED.compareAndSet(false, true)) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        }
    }
}
