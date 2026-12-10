package dev.smpcompanion.platform;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;

/**
 * Seul point de contact avec les touches : « appuie » sur avancer / sprint / sauter, relâche tout,
 * et détecte si l'utilisateur touche lui-même au clavier (pour lui rendre la main immédiatement).
 *
 * <p>On ne fait QUE simuler des touches : pas de paquets de position, pas de téléportation, aucun
 * changement de vitesse. Le déplacement reste soumis à la physique normale du jeu.
 *
 * <p>VERIFY(26.3) : (1) {@code KeyMapping.setDown}, {@code saveString}, {@code InputConstants.getKey(String)},
 * {@code InputConstants.isKeyDown(...)} et {@code Window.handle()} ont changé de signature à plusieurs
 * reprises (1.21.x → 26.x) ; (2) si l'entrée par KeyMapping est insuffisante en 26.3, la méthode propre est un
 * mixin sur {@code KeyboardInput}/{@code ClientInput} (c'est ce que fait Baritone avec {@code player.input}).
 */
final class InputDriver {

    private boolean wePressedSomething;

    void apply(Minecraft mc, boolean forward, boolean sprint, boolean jump) {
        Options o = mc.options;
        o.keyUp.setDown(forward);
        o.keySprint.setDown(sprint);
        o.keyJump.setDown(jump);
        wePressedSomething = true;
    }

    /** Relâche tout ce que nous avons pu enfoncer (à appeler à l'arrêt, ou quand l'écran change). */
    void release(Minecraft mc) {
        if (!wePressedSomething) return;
        Options o = mc.options;
        o.keyUp.setDown(false);
        o.keySprint.setDown(false);
        o.keyJump.setDown(false);
        wePressedSomething = false;
    }

    /**
     * L'utilisateur appuie-t-il physiquement sur une touche de déplacement ? On interroge l'état réel du
     * clavier (GLFW), indépendamment de l'état logique que nous posons nous-mêmes sur les KeyMapping.
     */
    boolean userIsMoving(Minecraft mc) {
        Options o = mc.options;
        return physicallyDown(mc, o.keyUp) || physicallyDown(mc, o.keyDown) || physicallyDown(mc, o.keyLeft)
                || physicallyDown(mc, o.keyRight) || physicallyDown(mc, o.keyShift);
    }

    private static boolean physicallyDown(Minecraft mc, KeyMapping mapping) {
        InputConstants.Key key = InputConstants.getKey(mapping.saveString());
        if (key.getType() != InputConstants.Type.KEYBOARD) return false;
        return InputConstants.isKeyDown(key.getValue());
    }
}
