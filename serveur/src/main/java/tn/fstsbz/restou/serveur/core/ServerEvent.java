package tn.fstsbz.restou.serveur.core;

/**
 * Evenement horodate diffuse en temps reel vers les journaux et le tableau de bord web.
 */
public record ServerEvent(
        long id,
        String timestamp,
        String category,
        String level,
        String message
) {
}
