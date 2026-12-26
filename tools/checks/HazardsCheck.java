package cc.orthrus.riven;

import cc.orthrus.riven.worldgen.CavePlans;
import cc.orthrus.riven.worldgen.GenerationMaps;
import cc.orthrus.riven.worldgen.LocalPlaces;
import cc.orthrus.riven.worldgen.RealmMap;
import cc.orthrus.riven.worldgen.RegionalIdentity;
import cc.orthrus.riven.worldgen.SubsurfaceClimate;
import cc.orthrus.riven.worldgen.TerrainHeightReference;
import cc.orthrus.riven.worldgen.TerrainMap;

import com.google.gson.JsonObject;

import dev.orthlib.api.challenge.LoadRules;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.minecraft.challenge.ChallengeStatus;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The thin air and deep heat of riven-hazards.json: where each starts, how long each takes to harm
 * and to pass through OrthLib's load arithmetic, the stages, the gas pocket's entry sound, and that
 * a bad file is refused.
 */
public final class HazardsCheck {
    private HazardsCheck() {}

    private static int checks;

    public static void main(String[] args) throws IOException {
        AirRules air = AirRules.shipped(name -> true, name -> true);

        // The table's rows and halfway between them; both ends hold.
        near(air.table(0.001), 4.5, 0, "below the first row");
        near(air.table(0.0022), 3.94, 0.001, "gas between rows");
        // Natural air bottoms out just under 0.01 and drains as it did before the gas rows.
        near(air.table(0.0098), 1.67, 0, "natural air's floor");
        near(air.table(0.010), 1.67, 0, "a row of natural air");
        near(air.table(0.018), 1.39, 0.001, "between rows");
        near(air.table(0.11), 0.55, 0, "a row");
        near(air.table(0.21), 0.165, 0.001, "below good air");
        near(air.table(0.25), 0, 0, "good air");
        near(air.table(1), 0, 0, "open air");

        // Nothing in the crust, 30% at Y-512, full from Y-800.
        near(air.strength(64), 0, 0, "surface");
        near(air.strength(-511), 0, 0, "above the start");
        near(air.strength(-512), 0.3, 1e-9, "start");
        near(air.strength(-656), 0.65, 1e-9, "half way down the ramp");
        near(air.strength(-800), 1, 1e-9, "end of the ramp");
        near(air.strength(-1664), 1, 1e-9, "floor");
        near(air.drain(-300, 0.01), 0, 0, "foul air in the crust");

        // Time from full to harm, seconds, at the brief's climate values.
        lasts(air, -512, 0.166, 967);
        lasts(air, -800, 0.118, 192);
        lasts(air, -1087, 0.099, 160);
        lasts(air, -1088, 0.026, 90);
        lasts(air, -1376, 0.016, 70);
        lasts(air, -1664, 0.010, 60);

        // In a gas pocket the air is a tenth.
        lasts(air, -1200, 0.0022, 25);
        lasts(air, -1344, 0.0017, 23);

        // Good air on a moved fault: no drain at any of those heights.
        for (double[] fault :
                new double[][] {{-512, 0.516}, {-800, 0.468}, {-1073, 0.433}, {-1087, 0.428}})
            near(air.rate((int) fault[0], fault[1]), 0, 0, "fault air at " + (int) fault[0]);

        // Empty to full in refillSeconds of good air; a held reserve does not move.
        double load = 1;
        int seconds = 0;
        Reading good = Reading.of(0.5, air.rate(-1664, 0.5));
        while (load > 1e-9) {
            load = LoadRules.next(load, good, 1, 20, air.refillRate());
            seconds++;
        }
        near(seconds, 20, 0, "refill seconds");
        near(LoadRules.next(0.4, Reading.hold(), 1, 20, 0.05), 0.4, 0, "held under water");

        // The head, not the feet, is what breathes; under water the reserve is held.
        near(
                RivenHazards.head(0.5, -512.5, 0.5, 1.62F).getY(),
                -511,
                0,
                "head of a standing player");
        near(RivenHazards.head(0.5, -512, 0.5, 0.4F).getY(), -512, 0, "head of a lying player");
        near(RivenHazards.reading(0.01, 0.0167, true).isHold() ? 1 : 0, 1, 0, "under water");
        Reading dry = RivenHazards.reading(0.01, 0.0167, false);
        near(dry.level(), 0.01, 0, "level out of water");
        near(dry.rate(), 0.0167, 0, "rate out of water");

        // Stages: the message at once, then 60, 45, 30, 20, 10 and harm at an empty reserve.
        double[] at = {0.001, 0.4, 0.55, 0.7, 0.8, 0.9, 1};
        near(air.stages.size(), at.length, 0, "stages");
        for (int i = 0; i < at.length; i++)
            near(air.stages.get(i).threshold(), at[i], 1e-9, "stage " + i);
        effects(air.stages.get(3), "minecraft:weakness 1", "minecraft:mining_fatigue 1");
        effects(air.stages.get(5), "minecraft:slowness 1");
        for (int i : new int[] {0, 1, 2, 4, 6}) effects(air.stages.get(i));
        Stage.Damage harm = air.stages.get(at.length - 1).damage().get();
        near(harm.health(), 2, 0, "harm");
        near(harm.everyTicks(), 80, 0, "harm period");

        refused("unknown key", j -> j.addProperty("startz", 1));
        refused("unknown key", j -> air(j).addProperty("startz", 1));
        refused("schema", j -> j.addProperty("schema", 2));
        refused("schema", j -> j.addProperty("schema", 1.5));
        refused("schema", j -> j.addProperty("schema", "1"));
        refused("one or more", j -> air(j).add("warnings", new com.google.gson.JsonArray()));
        refused("never drain more", j -> row(j, 4).set(1, new com.google.gson.JsonPrimitive(2.0)));
        near(air.neverDrains() ? 1 : 0, 0, 0, "shipped table drains");
        JsonObject still = shippedJson();
        for (com.google.gson.JsonElement r : air(still).getAsJsonArray("drain"))
            r.getAsJsonArray().set(1, new com.google.gson.JsonPrimitive(0));
        near(
                new AirRules(still, name -> true, name -> true).neverDrains() ? 1 : 0,
                1,
                0,
                "a table of zeros");
        refused("startStrength", j -> air(j).addProperty("startStrength", 1.5));
        refused("whole", j -> air(j).addProperty("rampBlocks", 2.5));
        refused("startY", j -> air(j).remove("startY"));
        refused("rows must rise", j -> row(j, 1).set(0, row(j, 0).get(0)));
        refused("last drain row", j -> air(j).getAsJsonArray("drain").remove(7));
        refused("from high to low", j -> warning(j, 2).addProperty("reserve", 70));
        refused("unknown key", j -> warning(j, 1).addProperty("volume", 1));
        refused("everyTicks", j -> air(j).getAsJsonObject("harm").addProperty("everyTicks", 10));
        refusedName("no effect named", name -> !name.equals("minecraft:weakness"), name -> true);
        refusedName("no sound named", name -> true, name -> false);

        gas(air);
        heat();
        game();
        files();
        identity();

        deepReading();
        System.out.println("Hazards: " + checks + " checks passed");
        System.exit(0);
    }

    private static void gas(AirRules air) {
        AirRules.GasEntry entry = air.gasEntry;
        near(entry.sound().equals("minecraft:block.fire.extinguish") ? 1 : 0, 1, 0, "gas sound");
        near(entry.volume(), 0.35, 0, "gas sound volume");
        near(entry.pauseSeconds(), 10, 0, "gas sound pause");
        JsonObject silent = shippedJson();
        air(silent).remove("gasEntry");
        near(
                new AirRules(silent, name -> true, name -> true).gasEntry == null ? 1 : 0,
                1,
                0,
                "a copy without the key");
        refused("gasEntry must be an object", j -> air(j).addProperty("gasEntry", 1));
        refused("unknown key", j -> gasEntry(j).addProperty("pitch", 1));
        refused("missing sound", j -> gasEntry(j).remove("sound"));
        refused("volume", j -> gasEntry(j).remove("volume"));
        refused("pauseSeconds", j -> gasEntry(j).addProperty("pauseSeconds", 1));
        refusedName("no sound named", name -> true, name -> !name.endsWith("extinguish"));

        // Once a second, as OrthLib asks: in gas where the string has a 1.
        heard("a stay", "1111111111111111111111111", "1000000000000000000000000");
        heard("a bob at the edge", "1010101100000000010000001", "1000000000000000000000000");
        heard("out for the pause", "1000000000100000000000100", "1000000000000000000000100");
        RivenHazards.GasEntries entries = new RivenHazards.GasEntries();
        UUID one = new UUID(0, 1), two = new UUID(0, 2);
        near(entries.enters(one, true, 0, 200) ? 1 : 0, 1, 0, "the first player");
        near(entries.enters(two, true, 20, 200) ? 1 : 0, 1, 0, "another player");
        near(entries.enters(one, true, 20, 200) ? 1 : 0, 0, 0, "the first player again");
        entries.clear();
        near(entries.enters(one, true, 40, 200) ? 1 : 0, 1, 0, "a new server");

        LocalPlaces.Place pocket = LocalPlaces.Place.GAS_POCKET;
        near(RivenHazards.gassed(pocket, 0.04, false, false, false) ? 1 : 0, 1, 0, "in gas");
        near(RivenHazards.gassed(pocket, 0.04, true, false, false) ? 1 : 0, 0, 0, "peaceful");
        near(RivenHazards.gassed(pocket, 0.04, false, true, false) ? 1 : 0, 0, 0, "under water");
        near(RivenHazards.gassed(pocket, 0.04, false, false, true) ? 1 : 0, 0, 0, "covered");
        near(RivenHazards.gassed(pocket, 0, false, false, false) ? 1 : 0, 0, 0, "no drain");
        for (LocalPlaces.Place other :
                new LocalPlaces.Place[] {LocalPlaces.Place.NONE, LocalPlaces.Place.SHAFT})
            near(
                    RivenHazards.gassed(other, 0.04, false, false, false) ? 1 : 0,
                    0,
                    0,
                    "no gas in " + other);
    }

    /** Which steps, a second apart, are heard with the shipped pause of 10 s. */
    private static void heard(String what, String inGas, String want) {
        RivenHazards.GasEntries entries = new RivenHazards.GasEntries();
        StringBuilder got = new StringBuilder();
        for (int i = 0; i < inGas.length(); i++)
            got.append(
                    entries.enters(new UUID(0, 1), inGas.charAt(i) == '1', 20L * i, 200) ? 1 : 0);
        checks++;
        if (!got.toString().equals(want))
            throw new AssertionError(what + ": heard " + got + " instead of " + want);
    }

    private static JsonObject gasEntry(JsonObject j) {
        return air(j).getAsJsonObject("gasEntry");
    }

    private static void heat() {
        HeatRules heat = HeatRules.shipped(name -> true, name -> true);

        // No load above Y-1376, whatever the temperature; none below 100 degrees C at any depth.
        for (int y : new int[] {255, 64, -512, -1375})
            near(heat.rate(y, 1000), 0, 0, "no load at " + y);
        for (int y : new int[] {-1376, -1520, -1664})
            near(heat.rate(y, 99.9), 0, 0, "no load below 100 at " + y);
        near(heat.rate(-1376, 100), 1.0 / 180, 1e-12, "load at 100");

        // Reported from 40 degrees C, and not under an exempting effect.
        near(heat.reading(64, 39.9, false).hasLevel() ? 1 : 0, 0, 0, "below 40");
        Reading mild = heat.reading(64, 40, false);
        near(mild.level(), 40, 0, "mild level");
        near(mild.rate(), 0, 0, "mild rate");
        Reading resisted = heat.reading(-1664, 113, true);
        near(resisted.hasLevel() || resisted.isHold() ? 1 : 0, 0, 0, "fire resistance");
        near(
                LoadRules.next(0.5, resisted, 1, 20, heat.fallRate()),
                0.5 - 1.0 / 60,
                1e-12,
                "cooling");
        near(
                heat.unless.equals(java.util.List.of("minecraft:fire_resistance")) ? 1 : 0,
                1,
                0,
                "exemption");

        // The three times of the brief, and between them.
        heats(heat, -1376, 101.5, 180);
        heats(heat, -1520, 107, 120);
        heats(heat, -1664, 113, 60);
        near(heat.seconds(-1448), 150, 1e-9, "between rows");
        near(heat.seconds(-1592), 90, 1e-9, "between rows");
        near(heat.seconds(-1700), 60, 0, "below the last row");

        // The fall: a full load is gone in a minute, in mild heat above and where there is none.
        for (Reading reading : new Reading[] {heat.reading(-1375, 101, false), Reading.nothing()}) {
            double load = 1;
            int seconds = 0;
            while (load > 1e-9 && seconds < 1000) {
                load = LoadRules.next(load, reading, 1, 20, heat.fallRate());
                seconds++;
            }
            near(seconds, 60, 0, "fall seconds");
        }

        // The message at once, the heartbeat at 40% and harm at a full load.
        double[] at = {0.001, 0.4, 1};
        near(heat.stages.size(), at.length, 0, "heat stages");
        for (int i = 0; i < at.length; i++)
            near(heat.stages.get(i).threshold(), at[i], 1e-9, "heat stage " + i);
        near(
                heat.stages.get(0).message().equals(java.util.Optional.of("riven.heat.deadly"))
                        ? 1
                        : 0,
                1,
                0,
                "message");
        Stage.Sound beat = heat.stages.get(1).sound().orElseThrow();
        near(beat.name().equals("minecraft:block.note.basedrum") ? 1 : 0, 1, 0, "heartbeat");
        near(beat.volume(), 1, 0, "heartbeat volume");
        near(beat.pitch(), 0.5, 0, "heartbeat pitch");
        near(beat.everyTicks(), 20, 0, "heartbeat period");
        Stage.Damage harm = heat.stages.get(at.length - 1).damage().get();
        near(harm.health(), 2, 0, "heat harm");
        near(harm.everyTicks(), 80, 0, "heat harm period");

        refusedHeat("no heat section", j -> j.remove("heat"));
        refusedHeat("heat must be an object", j -> j.addProperty("heat", 1));
        refusedHeat("unknown key", j -> heat(j).addProperty("starty", 1));
        refusedHeat("startY", j -> heat(j).remove("startY"));
        refusedHeat("lethalCelsius", j -> heat(j).addProperty("lethalCelsius", 39));
        refusedHeat("fallSeconds", j -> heat(j).addProperty("fallSeconds", 0));
        refusedHeat(
                "one row or more", j -> heat(j).add("fullLoad", new com.google.gson.JsonArray()));
        refusedHeat(
                "never fill faster",
                j -> fullRow(j, 2).set(1, new com.google.gson.JsonPrimitive(30)));
        refusedHeat(
                "row out of range",
                j -> fullRow(j, 2).set(0, new com.google.gson.JsonPrimitive(-1000)));
        refusedHeat("from low to high", j -> heatWarning(j, 1).addProperty("load", 0.001));
        refusedHeat("from low to high", j -> heatWarning(j, 1).addProperty("load", 1));
        refusedHeat(
                "warnings needs one or more",
                j -> heat(j).add("warnings", new com.google.gson.JsonArray()));
        refusedHeat("a fullLoad row is", j -> fullRow(j, 2).add(1));
        refusedHeat("rows must rise in y", j -> fullRow(j, 2).set(0, fullRow(j, 1).get(0)));
        refusedHeat("unknown key", j -> heatWarning(j, 1).addProperty("volume", 1));
        refusedHeat(
                "everyTicks", j -> heat(j).getAsJsonObject("harm").addProperty("everyTicks", 10));
        expect("no effect named", () -> new HeatRules(shippedJson(), name -> false, name -> true));
        expect("no sound named", () -> new HeatRules(shippedJson(), name -> true, name -> false));
        JsonObject open = shippedJson();
        heat(open).remove("unless");
        near(new HeatRules(open, name -> true, name -> true).unless.size(), 0, 0, "no exemption");
    }

    /** What the game does with the numbers: whose head, who is exempt or covered, which effects. */
    private static void game() {
        HeatRules heat = HeatRules.shipped(name -> true, name -> true);

        near(RivenHazards.exempt(List.of("a", "b"), "b"::equals) ? 1 : 0, 1, 0, "holds one");
        near(RivenHazards.exempt(List.of("a", "b"), "c"::equals) ? 1 : 0, 0, 0, "holds none");
        near(RivenHazards.exempt(List.<String>of(), "a"::equals) ? 1 : 0, 0, 0, "none exempts");

        // Feet at Y-1377 and the head at Y-1375, where the heat does not yet harm.
        List<Integer> looked = new ArrayList<>();
        RivenClimate.Here hot = here(113);
        Reading standing =
                RivenHazards.heatReading(
                        heat,
                        0.5,
                        -1376.5,
                        0.5,
                        1.62F,
                        false,
                        pos -> {
                            looked.add(pos.getY());
                            return hot;
                        });
        near(looked.equals(List.of(-1375)) ? 1 : 0, 1, 0, "climate at the head");
        near(standing.level(), 113, 0, "heat at the head");
        near(standing.rate(), 0, 0, "rate at the head");
        Reading exempt = RivenHazards.heatReading(heat, 0.5, -1664, 0.5, 1.62F, true, pos -> hot);
        near(exempt.hasLevel() || exempt.isHold() ? 1 : 0, 0, 0, "exempt player");
        Reading outside =
                RivenHazards.heatReading(heat, 0.5, -1664, 0.5, 1.62F, false, pos -> null);
        near(outside.hasLevel() || outside.isHold() ? 1 : 0, 0, 0, "no climate");

        near(RivenHazards.covered(Optional.empty()) ? 1 : 0, 0, 0, "no status");
        near(RivenHazards.covered(uncovered(0)) ? 1 : 0, 1, 0, "all blocked");
        near(RivenHazards.covered(uncovered(0.5)) ? 1 : 0, 0, 0, "half blocked");
        near(RivenHazards.covered(uncovered(1)) ? 1 : 0, 0, 0, "nothing blocked");

        near(RivenHazards.isHeat(40, new double[] {40, 100}) ? 1 : 0, 1, 0, "heat at 40");
        near(RivenHazards.isHeat(40, new double[] {39.9, 100}) ? 1 : 0, 0, 0, "heat below 40");
        near(RivenHazards.isHeat(40, null) ? 1 : 0, 0, 0, "no temperature");

        JsonObject tiring = new JsonObject();
        tiring.addProperty("id", "heat");
        tiring.addProperty("exhaustionPerSecond", 1);
        PlayerEffects.Effect effect = new PlayerEffects.Effect(tiring);
        acts(effect, false, true, true);
        acts(effect, false, false, true);
        acts(effect, true, false, true);
        acts(effect, true, true, false);

        List<String> registered = new ArrayList<>();
        AirRules air = AirRules.shipped(name -> true, name -> true);
        RivenHazards.register(
                (id, challenge, fallRate, stages, read) -> {
                    boolean isHeat = challenge == StandardChallenges.HEAT;
                    near(fallRate, isHeat ? heat.fallRate() : air.refillRate(), 0, id + " fall");
                    near(stages == (isHeat ? heat.stages : air.stages) ? 1 : 0, 1, 0, id);
                    registered.add(id);
                    return () -> {};
                },
                air,
                heat);
        near(
                registered.equals(List.of("riven:deep_air", "riven:deep_heat")) ? 1 : 0,
                1,
                0,
                "sources");
    }

    private static void acts(
            PlayerEffects.Effect effect, boolean covered, boolean ofHeat, boolean want) {
        boolean got = PlayerEffects.acts(effect, here(50), covered, range -> ofHeat);
        near(got ? 1 : 0, want ? 1 : 0, 0, "effect, covered " + covered + ", of heat " + ofHeat);
    }

    private static RivenClimate.Here here(double celsius) {
        RivenClimate.Here here = new RivenClimate.Here();
        here.climate.celsius = celsius;
        return here;
    }

    private static Optional<ChallengeStatus> uncovered(double share) {
        return Optional.of(new ChallengeStatus(0.5, 0, share, OptionalDouble.of(50), false));
    }

    /** A copy loads whole or not at all. */
    private static void files() throws IOException {
        Files.createDirectories(Path.of("build"));
        Path directory = Files.createTempDirectory(Path.of("build"), "hazards-");
        Path file = directory.resolve("hazards.json");
        try {
            JsonObject copy = shippedJson();
            air(copy).addProperty("startY", -600);
            Files.writeString(file, copy.toString());
            RivenHazards.Loaded whole = RivenHazards.load(file, name -> true, name -> true);
            near(whole.air().startY, -600, 0, "the copy's air");
            near(whole.from().equals(file.toString()) ? 1 : 0, 1, 0, "from the copy");

            copy.remove("heat");
            Files.writeString(file, copy.toString());
            RivenHazards.Loaded fallen = RivenHazards.load(file, name -> true, name -> true);
            near(fallen.air().startY, -512, 0, "air of a copy without heat");
            near(fallen.heat().startY, -1376, 0, "heat for a copy without heat");
            near(fallen.from().equals("Riven's shipped defaults") ? 1 : 0, 1, 0, "from Riven");
        } finally {
            Files.deleteIfExists(file);
            Files.delete(directory);
        }
    }

    /** Editing a gameplay file gives no world a new terrain identity. */
    private static void identity() {
        List<String> terrain = RegionalIdentity.terrain().stream().map(r -> r.resource).toList();
        near(terrain.contains("riven-content.json") ? 1 : 0, 1, 0, "content in the identity");
        near(terrain.contains(AirRules.RESOURCE) ? 1 : 0, 0, 0, "hazards in the identity");
        near(
                terrain.contains("riven-player-effects.json") ? 1 : 0,
                0,
                0,
                "player effects in the identity");
    }

    /** Steps one second at a time, as OrthLib does, until harm. */
    private static void heats(HeatRules heat, int y, double celsius, int expected) {
        Reading reading = heat.reading(y, celsius, false);
        double load = 0;
        int seconds = 0;
        while (load < 1 - 1e-9 && seconds < 100_000) {
            load = LoadRules.next(load, reading, 1, 20, heat.fallRate());
            seconds++;
        }
        System.out.printf(
                "Hazards: Y%d at %.1f C, harm after %d s (brief %d s)%n",
                y, celsius, seconds, expected);
        near(seconds, expected, 0, "heating time at " + y);
    }

    private static JsonObject heat(JsonObject j) {
        return j.getAsJsonObject("heat");
    }

    private static com.google.gson.JsonArray fullRow(JsonObject j, int i) {
        return heat(j).getAsJsonArray("fullLoad").get(i).getAsJsonArray();
    }

    private static JsonObject heatWarning(JsonObject j, int i) {
        return heat(j).getAsJsonArray("warnings").get(i).getAsJsonObject();
    }

    private static void refusedHeat(String reason, Consumer<JsonObject> spoil) {
        JsonObject j = shippedJson();
        spoil.accept(j);
        expect(reason, () -> new HeatRules(j, name -> true, name -> true));
    }

    /** The stage's effects, each as "name level". */
    private static void effects(Stage stage, String... want) {
        checks++;
        var got = stage.effects().stream().map(e -> e.name() + " " + e.level()).toList();
        if (!got.equals(java.util.List.of(want)))
            throw new AssertionError(
                    "effects at load "
                            + stage.threshold()
                            + ": "
                            + got
                            + " instead of "
                            + java.util.List.of(want));
    }

    /** Steps one second at a time, as OrthLib does, until harm. */
    private static void lasts(AirRules air, int y, double freshness, int expected) {
        Reading reading = Reading.of(freshness, air.rate(y, freshness));
        double load = 0;
        int seconds = 0;
        while (load < 1 - 1e-9 && seconds < 100_000) {
            load = LoadRules.next(load, reading, 1, 20, air.refillRate());
            seconds++;
        }
        System.out.printf(
                "Hazards: Y%d air %.3f drains %.3f/s, harm after %d s (brief %d s)%n",
                y, freshness, air.drain(y, freshness), seconds, expected);
        near(seconds, expected, expected * 0.04 + 1, "drain time at " + y);
    }

    private static JsonObject shippedJson() {
        return cc.orthrus.riven.worldgen.Rules.load(AirRules.RESOURCE, 1).json;
    }

    private static JsonObject air(JsonObject j) {
        return j.getAsJsonObject("air");
    }

    private static com.google.gson.JsonArray row(JsonObject j, int i) {
        return air(j).getAsJsonArray("drain").get(i).getAsJsonArray();
    }

    private static JsonObject warning(JsonObject j, int i) {
        return air(j).getAsJsonArray("warnings").get(i).getAsJsonObject();
    }

    private static void refused(String reason, Consumer<JsonObject> spoil) {
        JsonObject j = shippedJson();
        spoil.accept(j);
        expect(reason, () -> new AirRules(j, name -> true, name -> true));
    }

    private static void refusedName(
            String reason,
            java.util.function.Predicate<String> effect,
            java.util.function.Predicate<String> sound) {
        expect(reason, () -> new AirRules(shippedJson(), effect, sound));
    }

    private static void expect(String reason, Runnable load) {
        checks++;
        try {
            load.run();
        } catch (RuntimeException e) {
            if (String.valueOf(e.getMessage()).contains(reason)) return;
            throw new AssertionError("Refused for another reason than " + reason, e);
        }
        throw new AssertionError("Accepted a file that breaks: " + reason);
    }

    /** The climate a block below the crust floor reports holds the local places' rules. */
    private static void deepReading() {
        long seed = 8675309L;
        // The worldgen check's known gas pocket of this seed.
        int x = 514, y = -1353, z = -1850;
        TerrainMap.Sample s = new TerrainMap.Sample();
        new GenerationMaps(seed).terrain.sample(x, z, s);
        RivenClimate.Here here =
                RivenClimate.deep(
                        new RealmMap(seed, TerrainHeightReference.DEFAULT),
                        new LocalPlaces(new CavePlans(seed)),
                        s,
                        x,
                        y,
                        z);
        near(here.place == LocalPlaces.Place.GAS_POCKET ? 1 : 0, 1, 0, "gas in the climate");
        // Far under the natural air of the same block, as only the pocket's rule makes it.
        RealmMap realms = new RealmMap(seed, TerrainHeightReference.DEFAULT);
        double[] tops = new double[RealmMap.realms().size()];
        realms.tops(x, z, tops);
        double natural =
                SubsurfaceClimate.at(y, s, RealmMap.realm(y, tops), new SubsurfaceClimate.Reading())
                        .air;
        near(here.climate.air < natural / 2 ? 1 : 0, 1, 0, "gas pocket's air in the climate");
    }

    private static void near(double got, double want, double slack, String what) {
        checks++;
        if (!(Math.abs(got - want) <= slack))
            throw new AssertionError(what + ": " + got + " instead of " + want);
    }
}
