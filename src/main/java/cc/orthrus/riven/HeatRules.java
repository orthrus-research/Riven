package cc.orthrus.riven;

import cc.orthrus.riven.worldgen.Rules;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

/**
 * The deep heat of riven-hazards.json: what temperature is reported, where and how fast it harms,
 * and the stages on the way. Numbers only; {@link RivenHazards} hands them to OrthLib.
 */
final class HeatRules {
    /** Below this temperature there is nothing to report. */
    final double reportFromCelsius;

    /** At this height and below, the heat can harm. */
    final int startY;

    private final double lethalCelsius;
    private final double[][] fullLoad;
    private final double fallSeconds;

    /** The effects whose holder feels no heat. */
    final List<String> unless;

    final List<Stage> stages;

    /**
     * Reads the heat section of a hazards file. effect and sound say whether a name is registered;
     * {@link AirRules} checks what lies outside the section.
     *
     * @throws RuntimeException naming what is wrong with the file
     */
    HeatRules(JsonObject root, Predicate<String> effect, Predicate<String> sound) {
        if (!root.has("heat"))
            throw new IllegalStateException(
                    "there is no heat section: add it. Deleting the file writes a new one, but"
                            + " resets the air numbers too");
        JsonObject heat = AirRules.object(root, "heat");
        AirRules.known(
                heat,
                "reportFromCelsius",
                "startY",
                "lethalCelsius",
                "fullLoad",
                "fallSeconds",
                "unless",
                "warnings",
                "harm");
        reportFromCelsius = Rules.number(heat, "reportFromCelsius", 0, 1000);
        startY = AirRules.whole(heat, "startY", -1664, 255);
        lethalCelsius = Rules.number(heat, "lethalCelsius", reportFromCelsius, 1000);
        fullLoad = fullLoad(AirRules.array(heat, "fullLoad"), startY);
        fallSeconds = Rules.number(heat, "fallSeconds", 1, 3600);

        List<String> exempt = new ArrayList<>();
        if (heat.has("unless"))
            for (JsonElement e : AirRules.array(heat, "unless")) {
                String name = e.getAsString();
                if (!effect.test(name)) throw new IllegalStateException("no effect named " + name);
                exempt.add(name);
            }
        unless = Collections.unmodifiableList(exempt);

        List<Stage> list = new ArrayList<>();
        double below = 0;
        JsonArray warnings = AirRules.array(heat, "warnings");
        if (warnings.size() == 0) throw new IllegalStateException("warnings needs one or more");
        for (JsonElement e : warnings) {
            JsonObject w = e.getAsJsonObject();
            AirRules.known(w, "load", "message", "sound", "effects");
            double load = Rules.number(w, "load", 0, 1);
            if (!(load > below && load < 1))
                throw new IllegalStateException(
                        "warnings must run from low to high load, between 0 and 1: " + load);
            below = load;
            list.add(AirRules.warned(Stage.at(load), w, effect, sound));
        }
        list.add(AirRules.harm(heat));
        stages = Collections.unmodifiableList(list);
    }

    /** Riven's packaged defaults. */
    static HeatRules shipped(Predicate<String> effect, Predicate<String> sound) {
        return new HeatRules(Rules.load(AirRules.RESOURCE, 1).json, effect, sound);
    }

    /** The share of a full load lost each second while the load falls. */
    double fallRate() {
        return 1 / fallSeconds;
    }

    /** Seconds from no load to a full one at a height, interpolated between the rows. */
    double seconds(int y) {
        if (y <= fullLoad[0][0]) return fullLoad[0][1];
        for (int i = 1; i < fullLoad.length; i++)
            if (y <= fullLoad[i][0]) {
                double t = (y - fullLoad[i - 1][0]) / (fullLoad[i][0] - fullLoad[i - 1][0]);
                return fullLoad[i - 1][1] + t * (fullLoad[i][1] - fullLoad[i - 1][1]);
            }
        return fullLoad[fullLoad.length - 1][1];
    }

    /** The share of a full load gained each second: 0 above startY or in heat that only tires. */
    double rate(int y, double celsius) {
        return y > startY || celsius < lethalCelsius ? 0 : 1 / seconds(y);
    }

    /**
     * What a head at y reads in this heat. exempt says that the player holds an exempting effect.
     */
    Reading reading(int y, double celsius, boolean exempt) {
        if (exempt || celsius < reportFromCelsius) return Reading.nothing();
        return Reading.of(celsius, rate(y, celsius));
    }

    private static double[][] fullLoad(JsonArray rows, int startY) {
        if (rows.size() == 0) throw new IllegalStateException("fullLoad needs one row or more");
        double[][] out = new double[rows.size()][];
        for (int i = 0; i < out.length; i++) {
            JsonArray row = rows.get(i).getAsJsonArray();
            if (row.size() != 2) throw new IllegalStateException("a fullLoad row is [y, seconds]");
            double y = row.get(0).getAsDouble(), seconds = row.get(1).getAsDouble();
            if (!(y >= -1664 && y <= startY && seconds >= 1 && seconds <= 36000))
                throw new IllegalStateException("fullLoad row out of range: " + row);
            if (i > 0 && !(y > out[i - 1][0] && seconds >= out[i - 1][1]))
                throw new IllegalStateException(
                        "fullLoad rows must rise in y and never fill faster higher up: " + row);
            out[i] = new double[] {y, seconds};
        }
        return out;
    }
}
