package cc.orthrus.riven.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * An object within a packaged definition and its path there. Every value it is asked for is there and
 * of the kind asked for, or the error names its path.
 */
record Section(String path, JsonObject json) {
    /** The object under a key. */
    Section section(String key) {
        return section(key, value(key));
    }

    /** An entry of a list under a key, which must be an object. */
    Section section(String key, int entry, JsonArray list) {
        return section(key + "." + entry, list.get(entry));
    }

    private Section section(String key, JsonElement value) {
        if (!value.isJsonObject()) throw wrong(key, "an object", value);
        return new Section(at(key), value.getAsJsonObject());
    }

    JsonArray list(String key) {
        JsonElement value = value(key);
        if (!value.isJsonArray()) throw wrong(key, "a list", value);
        return value.getAsJsonArray();
    }

    String text(String key) {
        return text(key, value(key));
    }

    String text(String key, JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw wrong(key, "text", value);
        return value.getAsString();
    }

    double number(String key, double min, double max) {
        JsonElement value = value(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw wrong(key, "a number", value);
        double number = value.getAsDouble();
        // Not a number is in no range.
        if (!(number >= min && number <= max))
            throw wrong(key, "a number from " + min + " to " + max, value);
        return number;
    }

    int whole(String key, int min, int max) {
        double number = number(key, min, max);
        if (number != Math.rint(number)) throw wrong(key, "a whole number", value(key));
        return (int) number;
    }

    /** A seed: 1 to 16 hexadecimal digits after 0x. */
    long seed(String key) {
        String text = text(key);
        if (!text.matches("0x[0-9a-fA-F]{1,16}"))
            throw wrong(key, "a seed such as 0x1f", value(key));
        return Long.parseUnsignedLong(text.substring(2), 16);
    }

    /** An error that names the entry under a key. */
    IllegalStateException wrong(String key, String wanted, Object found) {
        return new IllegalStateException(at(key) + " must be " + wanted + ", not " + found);
    }

    private JsonElement value(String key) {
        JsonElement value = json.get(key);
        if (value == null) throw new IllegalStateException(at(key) + " is missing");
        return value;
    }

    private String at(String key) {
        return path + "." + key;
    }
}
