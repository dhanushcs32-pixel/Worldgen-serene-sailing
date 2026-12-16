package com.sereneworldgen;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.neoforged.fml.loading.LoadingModList;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Ensures Minecraft's static registries are bootstrapped exactly once per test JVM. */
public final class TestMinecraftBootstrap {
    private static final AtomicBoolean BOOTSTRAPPED = new AtomicBoolean(false);

    private TestMinecraftBootstrap() {}

    public static void ensureBootstrapped() {
        if (BOOTSTRAPPED.compareAndSet(false, true)) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        }
    }
}
