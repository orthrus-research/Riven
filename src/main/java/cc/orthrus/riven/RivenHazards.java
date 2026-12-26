package cc.orthrus.riven;

import cc.orthrus.riven.worldgen.LocalPlaces;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.minecraft.challenge.ChallengeSource;
import dev.orthlib.minecraft.challenge.ChallengeStatus;
import dev.orthlib.minecraft.challenge.Challenges;

import net.minecraft.block.material.Material;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.SPacketCustomSound;
import net.minecraft.potion.Potion;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Riven's thin air and deep heat as sources of OrthLib's air and heat challenges. Riven only says
 * how bad it is at a player's head; OrthLib keeps the load, shows it, warns and harms. The numbers
 * come from config/riven/hazards.json, written from riven-hazards.json on first run and read at
 * server start; a copy that fails to load leaves the shipped defaults in force.
 */
@SuppressWarnings("deprecation") // Instance JsonParser, as in Rules.
final class RivenHazards {
    private RivenHazards() {}

    private static final Logger LOG = LogManager.getLogger("riven");

    /** Saved with players' loads, so it never changes. */
    private static final String SOURCE = "riven:deep_air";

    private static final String HEAT_SOURCE = "riven:deep_heat";

    private static AirRules rules;
    private static HeatRules heat;
    private static List<Potion> heatExempt;
    private static String from;
    private static Challenges.Registration registration, heatRegistration;

    /** What one source's per-second climate lookups cost, for the command. Server thread. */
    private static final class Cost {
        long lookups, nanos, worst;

        void reset() {
            lookups = nanos = worst = 0;
        }

        RivenClimate.Here at(World world, BlockPos pos) {
            long start = System.nanoTime();
            RivenClimate.Here here = RivenClimate.at(world, pos);
            long took = System.nanoTime() - start;
            lookups++;
            nanos += took;
            worst = Math.max(worst, took);
            return here;
        }

        @Override
        public String toString() {
            return String.format(
                    Locale.ROOT,
                    "lookup mean %.1f us, worst %.1f us, of %d",
                    lookups == 0 ? 0 : nanos / 1000.0 / lookups,
                    worst / 1000.0,
                    lookups);
        }
    }

    private static final Cost airCost = new Cost(), heatCost = new Cost();

    /** Who has been in gas lately, so that a stay or a bob at its edge is one entry. */
    static final class GasEntries {
        private final Map<UUID, Long> last = new HashMap<>();

        /**
         * Notes a player's step, at the world's tick now. True where it is an entry into gas: the
         * first step in it, or the first after more than pause ticks out of it.
         */
        boolean enters(UUID player, boolean inGas, long now, long pause) {
            if (!inGas) return false;
            Long before = last.put(player, now);
            return before == null || now - before > pause;
        }

        void clear() {
            last.clear();
        }
    }

    /** Server thread. */
    private static final GasEntries gasEntries = new GasEntries();

    static void init(File configDirectory) {
        File file = new File(configDirectory, "riven" + File.separator + "hazards.json");
        if (!file.isFile())
            try (InputStream in = RivenHazards.class.getResourceAsStream("/" + AirRules.RESOURCE)) {
                Files.createDirectories(file.getParentFile().toPath());
                // Written aside and moved, so that a stopped server leaves no half a file.
                Path aside = file.toPath().resolveSibling(file.getName() + ".tmp");
                Files.copy(in, aside, StandardCopyOption.REPLACE_EXISTING);
                Files.move(aside, file.toPath(), StandardCopyOption.ATOMIC_MOVE);
                LOG.info("Riven hazards: wrote the shipped defaults to {}", file);
            } catch (IOException e) {
                LOG.warn("Riven hazards: cannot write {} ({})", file, e.toString());
            }
        Loaded loaded = load(file.toPath(), RivenHazards::effect, RivenHazards::sound);
        rules = loaded.air();
        heat = loaded.heat();
        from = loaded.from();
        LOG.info("Riven hazards: air and heat from {}", from);
        if (rules.neverDrains())
            LOG.warn(
                    "Riven hazards: the drain table of {} drains nothing, so the deep air never"
                            + " harms",
                    from);
        heatExempt = new ArrayList<>();
        for (String name : heat.unless) heatExempt.add(Potion.getPotionFromResourceLocation(name));
        airCost.reset();
        heatCost.reset();
        gasEntries.clear();
        if (registration != null) registration.close();
        if (heatRegistration != null) heatRegistration.close();
        Challenges.Registration[] both = register(Challenges::source, rules, heat);
        registration = both[0];
        heatRegistration = both[1];
    }

    /** The air and heat in force, and where they were read from. */
    record Loaded(AirRules air, HeatRules heat, String from) {}

    /** Both sections of a hazards file, or both of Riven's where anything in it is refused. */
    static Loaded load(Path file, Predicate<String> effect, Predicate<String> sound) {
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            JsonObject root = new JsonParser().parse(text).getAsJsonObject();
            return new Loaded(
                    new AirRules(root, effect, sound),
                    new HeatRules(root, effect, sound),
                    file.toString());
        } catch (IOException | RuntimeException e) {
            LOG.error(
                    "Riven hazards: {} is not valid ({}); nothing in it applies: Riven's shipped"
                            + " defaults are used for both air and heat",
                    file,
                    e.getMessage() != null ? e.getMessage() : e.toString());
            return new Loaded(
                    AirRules.shipped(effect, sound),
                    HeatRules.shipped(effect, sound),
                    "Riven's shipped defaults");
        }
    }

    /** {@link Challenges#source}, or a check's note of what would be registered. */
    interface Sources {
        Challenges.Registration source(
                String id,
                ChallengeKey challenge,
                double fallRate,
                List<Stage> stages,
                ChallengeSource read);
    }

    /** Registers the air source and the heat source, returned in that order. */
    static Challenges.Registration[] register(Sources sources, AirRules air, HeatRules heat) {
        return new Challenges.Registration[] {
            sources.source(
                    SOURCE,
                    StandardChallenges.AIR,
                    air.refillRate(),
                    air.stages,
                    RivenHazards::read),
            sources.source(
                    HEAT_SOURCE,
                    StandardChallenges.HEAT,
                    heat.fallRate(),
                    heat.stages,
                    RivenHazards::readHeat)
        };
    }

    private static boolean effect(String name) {
        return Potion.getPotionFromResourceLocation(name) != null;
    }

    private static boolean sound(String name) {
        return ForgeRegistries.SOUND_EVENTS.containsKey(new ResourceLocation(name));
    }

    private static BlockPos head(EntityPlayerMP player) {
        return head(player.posX, player.posY, player.posZ, player.getEyeHeight());
    }

    /** The block the head is in, of a player whose feet are at x, y, z. */
    static BlockPos head(double x, double y, double z, float eyeHeight) {
        return new BlockPos(x, y + eyeHeight, z);
    }

    /** What a head in this air reads. Under water the reserve is held. */
    static Reading reading(double air, double rate, boolean underWater) {
        return underWater ? Reading.hold() : Reading.of(air, rate);
    }

    /** OrthLib asks once a second for every player. */
    private static Reading read(EntityPlayerMP player, BlockPos feet) {
        BlockPos head = head(player);
        if (head.getY() > rules.startY) return Reading.nothing();
        RivenClimate.Here here = airCost.at(player.world, head);
        if (here == null) return Reading.nothing();
        double rate = rules.rate(head.getY(), here.climate.air);
        boolean underWater = player.isInsideOfMaterial(Material.WATER);
        if (rules.gasEntry != null) hearGas(player, head, here.place, rate, underWater);
        return reading(here.climate.air, rate, underWater);
    }

    /** OrthLib asks no creative or spectator player, so neither is looked at here. */
    private static void hearGas(
            EntityPlayerMP player,
            BlockPos head,
            LocalPlaces.Place place,
            double rate,
            boolean underWater) {
        AirRules.GasEntry entry = rules.gasEntry;
        boolean inGas =
                gassed(
                        place,
                        rate,
                        player.world.getDifficulty() == EnumDifficulty.PEACEFUL,
                        underWater,
                        covered(Challenges.status(player, StandardChallenges.AIR)));
        if (!gasEntries.enters(
                player.getUniqueID(),
                inGas,
                player.world.getTotalWorldTime(),
                entry.pauseSeconds() * 20L)) return;
        // Sent by name to this player alone.
        player.connection.sendPacket(
                new SPacketCustomSound(
                        entry.sound(),
                        SoundCategory.PLAYERS,
                        player.posX,
                        player.posY + player.getEyeHeight(),
                        player.posZ,
                        (float) entry.volume(),
                        1));
        LOG.info(
                "Riven hazards: gas pocket entry sound {} for {} at y={}",
                entry.sound(),
                player.getName(),
                head.getY());
    }

    /** Whether a player is in gas that can harm them. */
    static boolean gassed(
            LocalPlaces.Place place,
            double rate,
            boolean peaceful,
            boolean underWater,
            boolean covered) {
        return place == LocalPlaces.Place.GAS_POCKET
                && rate > 0
                && !peaceful
                && !underWater
                && !covered;
    }

    /** What /riven air prints: the air at the player's head and what it does to the player. */
    static String report(EntityPlayerMP player) {
        BlockPos head = head(player);
        RivenClimate.Here here = RivenClimate.at(player.world, head);
        String air = "-", drain = "0.000", place = "none";
        if (here != null) {
            air = String.format(Locale.ROOT, "%.3f", here.climate.air);
            drain = String.format(Locale.ROOT, "%.3f", rules.drain(head.getY(), here.climate.air));
            place = here.place.toString();
        }
        Optional<ChallengeStatus> status = Challenges.status(player, StandardChallenges.AIR);
        return String.format(
                Locale.ROOT,
                "Riven air: y=%d air=%s drain=%s/s place=%s load=%.3f uncovered=%s; %s",
                head.getY(),
                air,
                drain,
                place,
                status.map(ChallengeStatus::load).orElse(0.0),
                status.map(s -> String.format(Locale.ROOT, "%.2f", s.uncovered())).orElse("-"),
                airCost);
    }

    private static Reading readHeat(EntityPlayerMP player, BlockPos feet) {
        return heatReading(
                heat,
                player.posX,
                player.posY,
                player.posZ,
                player.getEyeHeight(),
                exempt(heatExempt, potion -> player.isPotionActive(potion)),
                pos -> heatCost.at(player.world, pos));
    }

    /** Whether a player holds one of the effects under which no heat is felt. */
    static <T> boolean exempt(List<T> unless, Predicate<? super T> holds) {
        return unless.stream().anyMatch(holds);
    }

    /**
     * What a player reads whose feet are at x, y, z, in the climate at the head. climate is null
     * where there is none to read.
     */
    static Reading heatReading(
            HeatRules heat,
            double x,
            double y,
            double z,
            float eyeHeight,
            boolean exempt,
            Function<BlockPos, RivenClimate.Here> climate) {
        BlockPos head = head(x, y, z, eyeHeight);
        RivenClimate.Here here = climate.apply(head);
        if (here == null) return Reading.nothing();
        return heat.reading(head.getY(), here.climate.celsius, exempt);
    }

    /** Whether an answer blocks all of the heat reaching a player, mild heat included. */
    static boolean heatCovered(EntityPlayerMP player) {
        return heat != null && covered(Challenges.status(player, StandardChallenges.HEAT));
    }

    /** Covered means that nothing is left uncovered, and not that there is no status. */
    static boolean covered(Optional<ChallengeStatus> status) {
        return status.filter(s -> s.uncovered() == 0).isPresent();
    }

    /** Whether a player effect with this temperature range is one of heat. */
    static boolean isHeat(double[] celsius) {
        return heat != null && isHeat(heat.reportFromCelsius, celsius);
    }

    /** An effect of heat starts no lower than the temperature reported as heat. */
    static boolean isHeat(double reportFromCelsius, double[] celsius) {
        return celsius != null && celsius[0] >= reportFromCelsius;
    }

    /** What /riven heat prints: the heat at the player's head and what it does to the player. */
    static String heatReport(EntityPlayerMP player) {
        BlockPos head = head(player);
        RivenClimate.Here here = RivenClimate.at(player.world, head);
        String celsius = "-", rate = "0.00000";
        if (here != null) {
            celsius = String.format(Locale.ROOT, "%.1f", here.climate.celsius);
            rate = String.format(Locale.ROOT, "%.5f", heat.rate(head.getY(), here.climate.celsius));
        }
        Optional<ChallengeStatus> status = Challenges.status(player, StandardChallenges.HEAT);
        return String.format(
                Locale.ROOT,
                "Riven heat: y=%d celsius=%s rate=%s/s load=%.3f uncovered=%s; %s",
                head.getY(),
                celsius,
                rate,
                status.map(ChallengeStatus::load).orElse(0.0),
                status.map(s -> String.format(Locale.ROOT, "%.2f", s.uncovered())).orElse("-"),
                heatCost);
    }
}
