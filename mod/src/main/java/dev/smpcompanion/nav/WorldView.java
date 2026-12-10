package dev.smpcompanion.nav;

/**
 * Vue en lecture seule du monde. Interface minimale pour que tout le module de navigation reste du
 * Java pur, testable sans Minecraft. Toujours appelée depuis le thread client.
 */
public interface WorldView {

    /** La colonne (x, z) est-elle dans un chunk chargé côté client ? */
    boolean isLoaded(int x, int z);

    Cell cell(int x, int y, int z);

    int minY();

    int maxY();
}
