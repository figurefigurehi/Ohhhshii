
package me.vesselmod;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** All the rules of the Vessel mod. */
public final class Vessel {

    private Vessel() {}

    private static final Identifier HEALTH_ID = Identifier.fromNamespaceAndPath("vesselmod", "role_health");
    private static final Identifier DAMAGE_ID = Identifier.fromNamespaceAndPath("vesselmod", "host_damage");
    private static final Identifier KILL_DAMAGE_ID = Identifier.fromNamespaceAndPath("vesselmod", "host_kill_damage");

    private static final Set<UUID> initialized = new HashSet<>();
    private static final Map<UUID, Set<String>> applied = new HashMap<>();
    private static final Map<UUID, Set<Integer>> glowing = new HashMap<>();
    private static final Map<String, Integer> cooldowns = new HashMap<>();
    private static boolean dirty;

    private static VesselConfig cfg() {
        return VesselMod.cfg;
    }

    // Lookups

    static ServerPlayer player(String uuid) {
        if (uuid == null || uuid.isEmpty() || VesselMod.server == null) return null;
        try {
            return VesselMod.server.getPlayerList().getPlayer(UUID.fromString(uuid));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static ServerPlayer host() {
        return player(cfg().host);
    }

    static boolean isHost(Entity e) {
        return e != null && e.getUUID().toString().equals(cfg().host);
    }

    static boolean isParasite(Entity e) {
        return e != null && e.getUUID().toString().equals(cfg().parasite);
    }

    static int level() {
        VesselConfig c = cfg();
        return Math.min(c.maxLevel, c.hostKills / Math.max(1, c.killsPerLevel));
    }

    private static Holder<MobEffect> effect(String id) {
        return BuiltInRegistries.MOB_EFFECT.get(Identifier.withDefaultNamespace(id)).orElse(null);
    }

    private static void bar(ServerPlayer p, String text, ChatFormatting color) {
        p.sendSystemMessage(Component.literal(text).withStyle(color), true);
    }

    // On / off

    static void activate() {
        VesselConfig c = cfg();
        c.active = true;
        c.save();
        initialized.clear();
        cooldowns.clear();
        for (ServerPlayer p : VesselMod.server.getPlayerList().getPlayers()) {
            if (isHost(p) || isParasite(p)) {
                applyRole(p);
                if (isParasite(p)) giveItems(p);
            } else {
                clear(p);
            }
        }
    }

    static void deactivate() {
        VesselConfig c = cfg();
        c.active = false;
        c.save();
        for (ServerPlayer p : VesselMod.server.getPlayerList().getPlayers()) {
            if (isHost(p) || isParasite(p)) clear(p);
        }
        initialized.clear();
        glowing.clear();
    }

    static void refreshAll() {
        if (!cfg().active) return;
        ServerPlayer h = host();
        ServerPlayer p = player(cfg().parasite);
        if (h != null) applyRole(h);
        if (p != null) applyRole(p);
    }

    static void onJoin(ServerPlayer p) {
        initialized.remove(p.getUUID());
        if (cfg().active && (isHost(p) || isParasite(p))) applyRole(p);
        else stripModifiers(p);
    }

    static void onRespawn(ServerPlayer p) {
        initialized.remove(p.getUUID());
        if (cfg().active && (isHost(p) || isParasite(p))) {
            applyRole(p);
            if (isParasite(p)) giveItems(p);
        }
    }

    // Roles

    private static void setMod(AttributeInstance inst, Identifier id, double amount, AttributeModifier.Operation op) {
        if (inst == null) return;
        AttributeModifier cur = inst.getModifier(id);
        if (cur != null && cur.amount() == amount && cur.operation() == op) return;
        inst.addOrReplacePermanentModifier(new AttributeModifier(id, amount, op));
    }

    private static void applyRole(ServerPlayer p) {
        VesselConfig c = cfg();
        boolean host = isHost(p);
        boolean first = initialized.add(p.getUUID());

        AttributeInstance hp = p.getAttribute(Attributes.MAX_HEALTH);
        double wanted = host ? c.hostHealth + level() * c.healthPerLevel : c.parasiteHealth;
        if (hp != null) setMod(hp, HEALTH_ID, Math.max(2.0, wanted) - hp.getBaseValue(), AttributeModifier.Operation.ADD_VALUE);

        AttributeInstance dmg = p.getAttribute(Attributes.ATTACK_DAMAGE);
        if (host) {
            setMod(dmg, DAMAGE_ID, c.hostDamageMultiplier - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
            setMod(dmg, KILL_DAMAGE_ID, level() * c.damagePerLevel, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        } else if (dmg != null) {
            dmg.removeModifier(DAMAGE_ID);
            dmg.removeModifier(KILL_DAMAGE_ID);
        }

        applyEffects(p, host ? c.hostEffects : c.parasiteEffects);
        if (first) p.setHealth(p.getMaxHealth());
    }

    private static void applyEffects(ServerPlayer p, Map<String, Integer> wanted) {
        Set<String> prev = applied.computeIfAbsent(p.getUUID(), k -> new HashSet<>());
        for (String id : new ArrayList<>(prev)) {
            if (wanted.getOrDefault(id, 0) <= 0) {
                Holder<MobEffect> e = effect(id);
                if (e != null) p.removeEffect(e);
                prev.remove(id);
            }
        }
        for (Map.Entry<String, Integer> en : wanted.entrySet()) {
            int lvl = en.getValue();
            if (lvl <= 0) continue;
            Holder<MobEffect> e = effect(en.getKey());
            if (e == null) continue;
            MobEffectInstance cur = p.getEffect(e);
            if (cur == null || cur.getAmplifier() != lvl - 1 || cur.getDuration() < 120) {
                p.addEffect(new MobEffectInstance(e, 400, lvl - 1, true, false, true));
            }
            prev.add(en.getKey());
        }
    }

    private static void stripModifiers(ServerPlayer p) {
        AttributeInstance hp = p.getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) hp.removeModifier(HEALTH_ID);
        AttributeInstance dmg = p.getAttribute(Attributes.ATTACK_DAMAGE);
        if (dmg != null) {
            dmg.removeModifier(DAMAGE_ID);
            dmg.removeModifier(KILL_DAMAGE_ID);
        }
    }

    private static void clear(ServerPlayer p) {
        stripModifiers(p);
        Set<String> prev = applied.remove(p.getUUID());
        if (prev != null) {
            for (String id : prev) {
                Holder<MobEffect> e = effect(id);
                if (e != null) p.removeEffect(e);
            }
        }
        removeItems(p);
        resetGlow(p);
    }

    // Ability items

    static ItemStack makeItem(boolean heal) {
        ItemStack s = new ItemStack(heal ? Items.GHAST_TEAR : Items.FERMENTED_SPIDER_EYE);
        s.set(DataComponents.CUSTOM_NAME, Component.literal(heal ? "Life Siphon" : "Hex")
                .withStyle(st -> st.withItalic(false).withColor(heal ? ChatFormatting.RED : ChatFormatting.DARK_PURPLE)));
        List<Component> lore = new ArrayList<>();
        String a = heal ? "Right-click: sacrifice hunger to heal the Host." : "Right-click: weaken enemies attacking the Host.";
        lore.add(Component.literal(a).withStyle(st -> st.withItalic(false).withColor(ChatFormatting.GRAY)));
        s.set(DataComponents.LORE, new ItemLore(lore));
        CompoundTag tag = new CompoundTag();
        tag.putBoolean(heal ? "vessel_heal" : "vessel_hex", true);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return s;
    }

    private static boolean isAbility(ItemStack s, String key) {
        if (s.isEmpty()) return false;
        CustomData d = s.get(DataComponents.CUSTOM_DATA);
        return d != null && d.copyTag().contains(key);
    }

    private static boolean isAnyAbility(ItemStack s) {
        return isAbility(s, "vessel_heal") || isAbility(s, "vessel_hex");
    }

    static void removeItems(ServerPlayer p) {
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            if (isAnyAbility(p.getInventory().getItem(i))) p.getInventory().setItem(i, ItemStack.EMPTY);
        }
    }

    static void giveItems(ServerPlayer p) {
        removeItems(p);
        for (boolean heal : new boolean[]{true, false}) {
            ItemStack s = makeItem(heal);
            if (!p.getInventory().add(s)) p.drop(s, false);
        }
    }

    static InteractionResult useItem(Player player, Level level, InteractionHand hand) {
        if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
        ItemStack s = player.getItemInHand(hand);
        if (isAbility(s, "vessel_heal")) {
            useHeal(sp);
            return InteractionResult.SUCCESS;
        }
        if (isAbility(s, "vessel_hex")) {
            useHex(sp);
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    private static boolean onCooldown(ServerPlayer p, String name) {
        Integer until = cooldowns.get(p.getUUID() + ":" + name);
        int now = VesselMod.server.getTickCount();
        if (until != null && now < until) {
            bar(p, "Cooldown: " + ((until - now) / 20 + 1) + "s", ChatFormatting.YELLOW);
            return true;
        }
        return false;
    }

    private static void startCooldown(ServerPlayer p, String name, int ticks) {
        cooldowns.put(p.getUUID() + ":" + name, VesselMod.server.getTickCount() + ticks);
    }

    private static void useHeal(ServerPlayer p) {
        VesselConfig c = cfg();
        if (!c.active || !isParasite(p)) {
            bar(p, "Only the Parasite can use this.", ChatFormatting.RED);
            return;
        }
        ServerPlayer h = host();
        if (h == null || !h.isAlive()) {
            bar(p, "Your Host isn't around.", ChatFormatting.RED);
            return;
        }
        if (onCooldown(p, "heal")) return;
        int food = p.getFoodData().getFoodLevel();
        if (food <= c.healHungerCost) {
            bar(p, "You're too hungry to sacrifice any more.", ChatFormatting.RED);
            return;
        }
        if (h.getHealth() >= h.getMaxHealth()) {
            bar(p, "Your Host is already at full health.", ChatFormatting.YELLOW);
            return;
        }
        p.getFoodData().setFoodLevel(food - c.healHungerCost);
        h.heal((float) c.healAmount);
        startCooldown(p, "heal", c.healCooldownTicks);
        if (h.level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.HEART, h.getX(), h.getY() + 1.0, h.getZ(), 6, 0.4, 0.5, 0.4, 0.02);
        }
        bar(p, "You gave your hunger to the Host.", ChatFormatting.RED);
    }

    private static void useHex(ServerPlayer p) {
        VesselConfig c = cfg();
        if (!c.active || !isParasite(p)) {
            bar(p, "Only the Parasite can use this.", ChatFormatting.RED);
            return;
        }
        ServerPlayer h = host();
        if (h == null || !h.isAlive()) {
            bar(p, "Your Host isn't around.", ChatFormatting.RED);
            return;
        }
        if (onCooldown(p, "hex")) return;

        Set<LivingEntity> targets = new LinkedHashSet<>();
        if (h.level() instanceof ServerLevel sl) {
            AABB box = h.getBoundingBox().inflate(c.hexRadius);
            for (Mob mob : sl.getEntitiesOfClass(Mob.class, box, x -> x.isAlive() && x.getTarget() == h)) targets.add(mob);
        }
        LivingEntity last = h.getLastHurtByMob();
        if (last != null && last.isAlive() && last != p && h.distanceTo(last) <= c.hexRadius) targets.add(last);
        if (targets.isEmpty()) {
            bar(p, "No enemies are attacking your Host.", ChatFormatting.YELLOW);
            return;
        }
        int food = p.getFoodData().getFoodLevel();
        if (food <= c.hexHungerCost) {
            bar(p, "You're too hungry to cast a Hex.", ChatFormatting.RED);
            return;
        }
        p.getFoodData().setFoodLevel(food - c.hexHungerCost);
        startCooldown(p, "hex", c.hexCooldownTicks);

        Holder<MobEffect> weak = effect("weakness");
        Holder<MobEffect> slow = effect("slowness");
        for (LivingEntity t : targets) {
            if (weak != null) t.addEffect(new MobEffectInstance(weak, c.hexDurationTicks, 1));
            if (slow != null) t.addEffect(new MobEffectInstance(slow, c.hexDurationTicks, 0));
            if (t.level() instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.WITCH, t.getX(), t.getY() + 1.0, t.getZ(), 12, 0.4, 0.6, 0.4, 0.05);
            }
        }
        bar(p, "Hexed " + targets.size() + " enemy(ies)!", ChatFormatting.DARK_PURPLE);
    }

    // Combat rules

    static boolean allowDamage(LivingEntity victim, DamageSource src, float amount) {
        if (!cfg().active) return true;
        Entity attacker = src.getEntity();
        if (attacker instanceof ServerPlayer sp && isParasite(sp) && victim instanceof Enemy) {
            bar(sp, "The Parasite cannot harm hostile mobs.", ChatFormatting.RED);
            return false;
        }
        return true;
    }

    static void afterDeath(LivingEntity victim, DamageSource src) {
        VesselConfig c = cfg();
        if (!c.active || !(victim instanceof Enemy)) return;
        Entity killer = src.getEntity();
        if (!isHost(killer)) return;
        int before = level();
        c.hostKills++;
        dirty = true;
        if (level() > before && killer instanceof ServerPlayer hp) {
            applyRole(hp);
            bar(hp, "The Host grows stronger! Level " + level(), ChatFormatting.GOLD);
        }
    }

    // Ticking

    static void tick(MinecraftServer server) {
        VesselConfig c = cfg();
        if (!c.active) return;
        int t = server.getTickCount();
        if (t % 20 == 0) refreshAll();
        if (t % Math.max(1, c.drainIntervalTicks) == 0) drainCheck();
        if (t % 10 == 0 && c.hostSeesEntities) updateGlow();
        if (t % 600 == 0 && dirty) {
            c.save();
            dirty = false;
        }
    }

    static void saveNow() {
        cfg().save();
        dirty = false;
    }

    private static void drainCheck() {
        VesselConfig c = cfg();
        ServerPlayer h = host();
        if (h == null || !h.isAlive() || h.isCreative() || h.isSpectator()) return;
        ServerPlayer p = player(c.parasite);

        boolean far;
        double dist = 0;
        if (p == null) {
            if (c.pauseDrainWhenParasiteOffline) return;
            far = true;
        } else if (!p.isAlive() || p.level() != h.level()) {
            far = true;
        } else {
            dist = h.distanceTo(p);
            far = dist > c.maxDistance;
        }

        if (far) {
            if (h.level() instanceof ServerLevel sl) {
                h.hurtServer(sl, sl.damageSources().magic(), (float) c.drainAmount);
            }
            bar(h, "You are too far from your Parasite!", ChatFormatting.RED);
        } else if (dist > c.maxDistance * 0.75) {
            bar(h, "Stay close to your Parasite...", ChatFormatting.YELLOW);
        }
    }

    // Host sees entities through walls

    private static void sendFlags(ServerPlayer to, Entity e, boolean glow) {
        int f = 0;
        if (e.isOnFire()) f |= 0x01;
        if (e.isCrouching()) f |= 0x02;
        if (e.isSprinting()) f |= 0x08;
        if (e.isSwimming()) f |= 0x10;
        if (e.isInvisible()) f |= 0x20;
        if (glow || e.isCurrentlyGlowing()) f |= 0x40;
        if (e instanceof LivingEntity le && le.isFallFlying()) f |= 0x80;
        List<SynchedEntityData.DataValue<?>> values = new ArrayList<>();
        values.add(new SynchedEntityData.DataValue<>(0, EntityDataSerializers.BYTE, (byte) f));
        to.connection.send(new ClientboundSetEntityDataPacket(e.getId(), values));
    }

    private static void updateGlow() {
        ServerPlayer h = host();
        if (h == null) return;
        Set<Integer> prev = glowing.computeIfAbsent(h.getUUID(), k -> new HashSet<>());
        Set<Integer> now = new HashSet<>();
        if (h.isAlive() && h.level() instanceof ServerLevel sl) {
            AABB box = h.getBoundingBox().inflate(cfg().glowRange);
            for (Entity e : sl.getEntities((Entity) null, box, x -> x instanceof LivingEntity && x != h && x.isAlive())) {
                now.add(e.getId());
                sendFlags(h, e, true);
            }
        }
        for (int id : prev) {
            if (!now.contains(id)) {
                Entity e = h.level().getEntity(id);
                if (e != null) sendFlags(h, e, false);
            }
        }
        prev.clear();
        prev.addAll(now);
    }

    private static void resetGlow(ServerPlayer p) {
        Set<Integer> prev = glowing.remove(p.getUUID());
        if (prev == null) return;
        for (int id : prev) {
            Entity e = p.level().getEntity(id);
            if (e != null) sendFlags(p, e, false);
        }
    }
    
    // Admin GUI

    static void openGui(ServerPlayer admin) {
        if (VesselMod.server == null) return;

        Gui gui = new Gui(Component.literal("Vessel Mod"));

        gui.set(4, Gui.item(
                Items.BOOK,
                ChatFormatting.GOLD,
                "Vessel Mod",
                "Status: " + (cfg().active ? "ACTIVE" : "INACTIVE"),
                "Click a player to select Host",
                "Shift-click to select Parasite"
        ), null);

        int slot = 10;

        for (ServerPlayer target : VesselMod.server.getPlayerList().getPlayers()) {
            if (slot > 43) break;

            String name = target.getName().getString();
            String uuid = target.getUUID().toString();

            boolean selectedHost = uuid.equals(cfg().host);
            boolean selectedParasite = uuid.equals(cfg().parasite);

            gui.set(slot, Gui.item(
                    Items.PLAYER_HEAD,
                    selectedHost ? ChatFormatting.RED :
                    selectedParasite ? ChatFormatting.LIGHT_PURPLE :
                    ChatFormatting.WHITE,
                    name,
                    selectedHost ? "Current Host" :
                    selectedParasite ? "Current Parasite" :
                    "Click: Select Host",
                    "Shift-click: Select Parasite"
            ), (player, button, shift) -> {

                if (shift) {
                    cfg().parasite = uuid;
                    cfg().parasiteName = name;
                } else {
                    cfg().host = uuid;
                    cfg().hostName = name;
                }

                cfg().save();
                openGui(player);
            });

            slot++;
        }

        gui.set(47, Gui.item(
                Items.LIME_DYE,
                ChatFormatting.GREEN,
                "Activate",
                "Start the challenge"
        ), (player, button, shift) -> {

            if (cfg().host.isEmpty() || cfg().parasite.isEmpty()) {
                player.sendSystemMessage(
                        Component.literal("Select both players first!")
                                .withStyle(ChatFormatting.RED)
                );
                return;
            }

            if (cfg().host.equals(cfg().parasite)) {
                player.sendSystemMessage(
                        Component.literal("Choose two different players!")
                                .withStyle(ChatFormatting.RED)
                );
                return;
            }

            activate();
            openGui(player);
        });

        gui.set(51, Gui.item(
                Items.BARRIER,
                ChatFormatting.RED,
                "Deactivate",
                "Stop the challenge"
        ), (player, button, shift) -> {
            deactivate();
            openGui(player);
        });

        gui.open(admin);
    }
 
}
