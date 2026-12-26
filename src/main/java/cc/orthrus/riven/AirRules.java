package cc.orthrus.riven;

import cc.orthrus.riven.worldgen.Rules;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.orthlib.api.challenge.Stage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The thin air of riven-hazards.json: how fast the reserve drains at a height and an air freshness,
 * and the stages on the way to harm. Numbers only; {@link RivenHazards} hands them to OrthLib.
 */
final class AirRules {
    static final String RESOURCE = "riven-hazards.json";

    /** The whole reserve, in the units the file counts in. */
    private static final double RESERVE = 100;

    final int startY;
    private final double refillSeconds;
    final List<Stage> stages;

    /** The sound of stepping into gas, or null where the file leaves it out. */
    final GasEntry gasEntry;

    private final double startStrength;
    private final int rampBlocks;
    private final double[][] drain;

    /** A sound, and the seconds out of the gas before it is heard again. */
    record GasEntry(String sound, double volume, int pauseSeconds) {}

    /**
     * Reads a hazards file. effect and sound say whether a name is registered.
     *
     * @throws RuntimeException naming what is wrong with the file
     */
    AirRules(JsonObject root, Predicate<String> effect, Predicate<String> sound) {
        known(root, "schema", "revision", "about", "air", "heat", "contract");
        JsonElement schema = root.get("schema");
        if (schema == null
                || !schema.isJsonPrimitive()
                || !schema.getAsJsonPrimitive().isNumber()
                || schema.getAsDouble() != 1) throw new IllegalStateException("schema must be 1");
        JsonObject air = object(root, "air");
        known(
                air,
                "startY",
                "startStrength",
                "rampBlocks",
                "drain",
                "refillSeconds",
                "warnings",
                "harm",
                "gasEntry");
        startY = whole(air, "startY", -1664, 255);
        startStrength = Rules.number(air, "startStrength", 0, 1);
        rampBlocks = whole(air, "rampBlocks", 1, 4096);
        refillSeconds = Rules.number(air, "refillSeconds", 1, 3600);
        drain = drain(array(air, "drain"));

        List<Stage> list = new ArrayList<>();
        double above = RESERVE;
        JsonArray warnings = array(air, "warnings");
        if (warnings.size() == 0) throw new IllegalStateException("warnings needs one or more");
        for (JsonElement e : warnings) {
            JsonObject w = e.getAsJsonObject();
            known(w, "reserve", "message", "sound", "effects");
            double reserve = Rules.number(w, "reserve", 0, RESERVE);
            if (!(reserve < above && reserve > 0))
                throw new IllegalStateException(
                        "warnings must run from high to low reserve, between 0 and 100: "
                                + reserve);
            above = reserve;
            list.add(warned(Stage.at((RESERVE - reserve) / RESERVE), w, effect, sound));
        }
        list.add(harm(air));
        stages = Collections.unmodifiableList(list);
        gasEntry = air.has("gasEntry") ? gasEntry(object(air, "gasEntry"), sound) : null;
    }

    private static GasEntry gasEntry(JsonObject j, Predicate<String> sound) {
        known(j, "sound", "volume", "pauseSeconds");
        return new GasEntry(
                registered(j, "sound", sound),
                Rules.number(j, "volume", 0, 10),
                // A player is asked once a second, so a shorter pause would repeat in the gas.
                whole(j, "pauseSeconds", 2, 3600));
    }

    /** Riven's packaged defaults. */
    static AirRules shipped(Predicate<String> effect, Predicate<String> sound) {
        return new AirRules(Rules.load(RESOURCE, 1).json, effect, sound);
    }

    /** The share of the full load that good air takes off each second. */
    double refillRate() {
        return 1 / refillSeconds;
    }

    /** Whether the table drains nothing at any air, so that no one is ever harmed. */
    boolean neverDrains() {
        return drain[0][1] == 0;
    }

    /** Reserve units lost per second at full strength, interpolated between the table's rows. */
    double table(double air) {
        if (air <= drain[0][0]) return drain[0][1];
        for (int i = 1; i < drain.length; i++)
            if (air <= drain[i][0]) {
                double t = (air - drain[i - 1][0]) / (drain[i][0] - drain[i - 1][0]);
                return drain[i - 1][1] + t * (drain[i][1] - drain[i - 1][1]);
            }
        return 0;
    }

    /** The share of the table's drain that acts at a height: 0 above startY. */
    double strength(int y) {
        if (y > startY) return 0;
        double ramp = Math.min(1, (startY - y) / (double) rampBlocks);
        return startStrength + (1 - startStrength) * ramp;
    }

    /** Reserve units lost per second by a head at y in this air. */
    double drain(int y, double air) {
        return table(air) * strength(y);
    }

    /** The same as a share of the full load, which is what OrthLib counts. */
    double rate(int y, double air) {
        return drain(y, air) / RESERVE;
    }

    private static double[][] drain(JsonArray rows) {
        if (rows.size() < 2) throw new IllegalStateException("drain needs two rows or more");
        double[][] out = new double[rows.size()][];
        for (int i = 0; i < out.length; i++) {
            JsonArray row = rows.get(i).getAsJsonArray();
            if (row.size() != 2) throw new IllegalStateException("a drain row is [air, units]");
            double air = row.get(0).getAsDouble(), units = row.get(1).getAsDouble();
            if (!(air >= 0 && air <= 1 && units >= 0 && units <= RESERVE))
                throw new IllegalStateException("drain row out of range: " + row);
            if (i > 0 && !(air > out[i - 1][0] && units <= out[i - 1][1]))
                throw new IllegalStateException(
                        "drain rows must rise in air and never drain more in better air: " + row);
            out[i] = new double[] {air, units};
        }
        if (out[out.length - 1][1] != 0)
            throw new IllegalStateException("the last drain row must drain 0");
        return out;
    }

    /** A warning's message, sound and effects, on the stage it applies from. */
    static Stage warned(
            Stage stage, JsonObject w, Predicate<String> effect, Predicate<String> sound) {
        if (w.has("message")) stage = stage.message(w.get("message").getAsString());
        if (w.has("sound")) {
            JsonObject s = object(w, "sound");
            known(s, "sound", "volume", "pitch", "everyTicks");
            stage =
                    stage.sound(
                            registered(s, "sound", sound),
                            Rules.number(s, "volume", 0, 10),
                            Rules.number(s, "pitch", 0.5, 2),
                            whole(s, "everyTicks", 20, 72000));
        }
        if (w.has("effects"))
            for (JsonElement f : array(w, "effects")) {
                JsonObject p = f.getAsJsonObject();
                known(p, "effect", "level");
                stage = stage.effect(registered(p, "effect", effect), whole(p, "level", 1, 128));
            }
        return stage;
    }

    /** The stage of the full load, from a section's harm. */
    static Stage harm(JsonObject section) {
        JsonObject harm = object(section, "harm");
        known(harm, "health", "everyTicks");
        return Stage.at(1)
                .damage(
                        Rules.number(harm, "health", 0.5, 1000),
                        whole(harm, "everyTicks", 20, 72000));
    }

    static String registered(JsonObject j, String key, Predicate<String> exists) {
        if (!j.has(key)) throw new IllegalStateException("missing " + key);
        String name = j.get(key).getAsString();
        if (!exists.test(name)) throw new IllegalStateException("no " + key + " named " + name);
        return name;
    }

    static JsonObject object(JsonObject j, String key) {
        if (!j.has(key) || !j.get(key).isJsonObject())
            throw new IllegalStateException(key + " must be an object");
        return j.getAsJsonObject(key);
    }

    static JsonArray array(JsonObject j, String key) {
        if (!j.has(key) || !j.get(key).isJsonArray())
            throw new IllegalStateException(key + " must be a list");
        return j.getAsJsonArray(key);
    }

    static int whole(JsonObject j, String key, int min, int max) {
        double value = Rules.number(j, key, min, max);
        if (value != Math.rint(value))
            throw new IllegalStateException(key + " must be a whole number: " + value);
        return (int) value;
    }

    /** A misspelt key would silently drop a setting, so every key must be known. */
    static void known(JsonObject j, String... keys) {
        Set<String> allowed = new HashSet<>(Arrays.asList(keys));
        for (Map.Entry<String, JsonElement> e : j.entrySet())
            if (!allowed.contains(e.getKey()))
                throw new IllegalStateException("unknown key " + e.getKey());
    }
}
