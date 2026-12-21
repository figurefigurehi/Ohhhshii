
package me.vesselmod;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public class VesselConfig {

    public boolean active = false;

    public String host = "";
    public String hostName = "";
    public String parasite = "";
    public String parasiteName = "";

    public double hostHealth = 40.0;
    public double parasiteHealth = 20.0;
    public double hostDamageMultiplier = 2.0;

    public Map<String, Integer> hostEffects = new LinkedHashMap<>();
    public Map<String, Integer> parasiteEffects = new LinkedHashMap<>();

    public int hostKills = 0;
    public int killsPerLevel = 5;
    public double healthPerLevel = 1.0;
    public double damagePerLevel = 0.03;
    public int maxLevel = 20;

    public double maxDistance = 32.0;
    public int drainIntervalTicks = 40;
    public double drainAmount = 1.0;
    public boolean pauseDrainWhenParasiteOffline = true;

    public boolean hostSeesEntities = true;
    public double glowRange = 48.0;

    public double healAmount = 6.0;
    public int healHungerCost = 4;
    public int healCooldownTicks = 40;
    public int hexHungerCost = 2;
    public int hexDurationTicks = 200;
    public int hexCooldownTicks = 300;
    public double hexRadius = 24.0;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("vesselmod.json");
    }

    public static VesselConfig load() {
        Path p = path();
        if (Files.exists(p)) {
            try {
                VesselConfig c = GSON.fromJson(Files.readString(p), VesselConfig.class);
                if (c != null) {
                    if (c.hostEffects == null) c.hostEffects = new LinkedHashMap<>();
                    if (c.parasiteEffects == null) c.parasiteEffects = new LinkedHashMap<>();
                    return c;
                }
            } catch (Exception ex) {
                System.err.println("[vesselmod] Could not read config, using defaults: " + ex.getMessage());
            }
        }
        VesselConfig fresh = new VesselConfig();
        fresh.save();
        return fresh;
    }

    public void save() {
        try {
            Files.createDirectories(path().getParent());
            Files.writeString(path(), GSON.toJson(this));
        } catch (IOException ex) {
            System.err.println("[vesselmod] Could not save config: " + ex.getMessage());
        }
    }
}
