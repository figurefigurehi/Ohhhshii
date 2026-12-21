package me.vesselmod;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.commands.Commands;

public final class VesselMod implements ModInitializer {

    public static VesselConfig cfg;
    public static MinecraftServer server;

    @Override
    public void onInitialize() {

        System.out.println("[VesselMod] Initializing...");

        cfg = VesselConfig.load();

        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            System.out.println("[VesselMod] Server started!");
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            Vessel.saveNow();
            server = null;
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> {
            Vessel.onJoin(handler.player);
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            Vessel.onRespawn(newPlayer);
        });

        UseItemCallback.EVENT.register(Vessel::useItem);

        ServerLivingEntityEvents.ALLOW_DAMAGE.register(Vessel::allowDamage);

        ServerLivingEntityEvents.AFTER_DEATH.register(Vessel::afterDeath);

        ServerTickEvents.END_SERVER_TICK.register(Vessel::tick);
        
                // Operator-only Vessel command
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(
                Commands.literal("vessel")
                    .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                    .executes(context -> {
                        var player = context.getSource().getPlayer();

                        if (player == null) {
                            return 0;
                        }

                        Vessel.openGui(player);
                        return 1;
                    })
            );
        });

        System.out.println("[VesselMod] Successfully initialized!");
    }
}
