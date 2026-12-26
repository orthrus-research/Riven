package cc.orthrus.riven;

import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.client.challenge.ChallengeLook;
import dev.orthlib.client.challenge.ChallengeLooks;
import dev.orthlib.minecraft.challenge.ChallengeStatus;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;

import org.lwjgl.opengl.GL11;

/** How the heat meter looks. Client only: only a client may name this class. */
final class RivenHeatLook {
    private RivenHeatLook() {}

    /** The load from which the screen's edge shimmers red. */
    private static final double SHIMMER_FROM = 0.7;

    /** How far in from each edge the shimmer reaches, as a share of the screen. */
    private static final double BAND = 0.18;

    static void register() {
        ChallengeLooks.register(
                "riven:heat",
                StandardChallenges.HEAT,
                ChallengeLook.plain()
                        .icon(new ResourceLocation("riven", "textures/gui/heat.png"))
                        .color(0xE0702A)
                        .edges(RivenHeatLook::shimmer));
    }

    /** A red band at the edges that swells and ebbs once a second, stronger towards a full load. */
    private static void shimmer(ChallengeStatus status, ChallengeLook.Area area) {
        if (status.load() < SHIMMER_FROM) return;
        double grown = Math.min(1, (status.load() - SHIMMER_FROM) / (1 - SHIMMER_FROM));
        double wave = StrictMath.sin(Minecraft.getSystemTime() % 1000 / 1000.0 * 2 * Math.PI);
        float alpha = (float) (area.strength() * (0.35 + 0.35 * grown) * (0.8 + 0.2 * wave));

        double left = area.left(), top = area.top();
        double right = left + area.width(), bottom = top + area.height();
        double x = area.width() * BAND, y = area.height() * BAND;
        double[][] outer = {{left, top}, {left, bottom}, {right, bottom}, {right, top}};
        double[][] inner = {
            {left + x, top + y},
            {left + x, bottom - y},
            {right - x, bottom - y},
            {right - x, top + y}
        };

        GlStateManager.disableTexture2D();
        GlStateManager.disableAlpha();
        GlStateManager.shadeModel(GL11.GL_SMOOTH);
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) % 4;
            vertex(buffer, outer[i], alpha);
            vertex(buffer, outer[next], alpha);
            vertex(buffer, inner[next], 0);
            vertex(buffer, inner[i], 0);
        }
        tessellator.draw();
        GlStateManager.shadeModel(GL11.GL_FLAT);
        GlStateManager.enableAlpha();
        GlStateManager.enableTexture2D();
    }

    private static void vertex(BufferBuilder buffer, double[] at, float alpha) {
        buffer.pos(at[0], at[1], 0).color(0.69F, 0.06F, 0.0F, alpha).endVertex();
    }
}
