package cc.orthrus.riven.worldgen;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** The complete, frozen geometry inputs shared by one world's derived regional entries. */
public final class RegionalIdentity {
    /**
     * Gameplay numbers, read by the server for its players. No column is made from them, so editing
     * one must not give a world a new terrain identity.
     */
    private static final List<String> GAMEPLAY =
            List.of("riven-hazards.json", "riven-player-effects.json");

    private final byte[] manifest;
    final String namespace;

    private RegionalIdentity(long seed, WorldScale world, List<Rules> definitions) {
        RegionalData.Writer out = new RegionalData.Writer();
        out.integer(TerrainMap.VERSION);
        out.longValue(seed);
        out.longValue(Double.doubleToRawLongBits(world.layout));
        out.integer(definitions.size());
        for (Rules definition : definitions) {
            out.bytes(definition.resource.getBytes(StandardCharsets.UTF_8));
            out.raw(HexFormat.of().parseHex(definition.fingerprint));
        }
        manifest = out.finish();
        namespace = Rules.sha256(manifest);
    }

    /**
     * Eagerly hashes the packaged catalogue but its {@link #GAMEPLAY} files, including rules not
     * yet used by a lazy map. Geometry does not read the world's resolved block-role mappings or
     * biome colours.
     */
    public static RegionalIdentity capture(long seed, WorldScale world) {
        return new RegionalIdentity(seed, world, terrain());
    }

    /** The packaged definitions that make the identity. */
    public static List<Rules> terrain() {
        List<Rules> terrain = new ArrayList<>(Definitions.loadAll());
        terrain.removeIf(rules -> GAMEPLAY.contains(rules.resource));
        return terrain;
    }

    /**
     * The identity as a SHA-256: equal for two sides exactly when their terrain version, seed,
     * layout scale bits and every packaged terrain definition's fingerprint are equal.
     */
    public String hash() {
        return namespace;
    }

    void write(RegionalData.Writer out) {
        out.bytes(manifest);
    }

    void verify(RegionalData.Reader in) throws RegionalData.Malformed {
        in.expect(manifest);
    }
}
