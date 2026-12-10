package dev.smpcompanion.nav;

/**
 * Classification d'un bloc du point de vue d'un marcheur. C'est la seule chose que le pathfinder
 * sait du monde : la couche Minecraft traduit chaque BlockState en l'une de ces valeurs.
 *
 * <p>Choix volontairement conservateurs : tout bloc à collision partielle (dalle, escalier, barrière,
 * mur) est {@link #SOLID}. Le chemin passera donc par des sauts plutôt que par des « demi-marches »,
 * ce qui est un peu moins optimal mais ne bloque jamais le joueur.
 */
public enum Cell {
    /** Pas de collision (air, herbe, torche...). Le corps peut s'y trouver. */
    AIR,
    /** Collision : on peut s'y tenir dessus, on ne peut pas le traverser. */
    SOLID,
    /** Eau (source ou courant). Traversable à la nage, jamais mortelle. */
    WATER,
    /** Échelle, liane : on peut y monter/descendre. */
    CLIMBABLE,
    /** À éviter absolument : lave, feu, magma, cactus, buisson de baies, toile, neige poudreuse... */
    DANGER
}
