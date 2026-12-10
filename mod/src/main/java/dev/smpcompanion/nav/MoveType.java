package dev.smpcompanion.nav;

/** Comment on arrive sur un nœud du chemin. Sert au suiveur (quand sauter, quand lisser). */
public enum MoveType {
    START,
    /** Un bloc en ligne droite sur le même niveau. */
    TRAVERSE,
    /** Diagonale sur le même niveau (sans « couper » un coin plein). */
    DIAGONAL,
    /** Un bloc plus haut : il faut sauter. */
    ASCEND,
    /** Un à {@code maxFall} blocs plus bas : on marche dans le vide et on tombe. */
    DESCEND,
    CLIMB_UP,
    CLIMB_DOWN
}
