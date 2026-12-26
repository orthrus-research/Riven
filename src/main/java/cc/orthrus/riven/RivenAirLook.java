package cc.orthrus.riven;

import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.client.challenge.ChallengeLook;
import dev.orthlib.client.challenge.ChallengeLooks;

import net.minecraft.util.ResourceLocation;

/** How the air meter looks. Client only: only a client may name this class. */
final class RivenAirLook {
    private RivenAirLook() {}

    static void register() {
        // The edges darken from reserve 10.
        ChallengeLooks.register(
                "riven:air",
                StandardChallenges.AIR,
                ChallengeLook.plain()
                        .icon(new ResourceLocation("riven", "textures/gui/breath.png"))
                        .color(0xA9C8D6)
                        .edges(0x000000, 0.9));
    }
}
