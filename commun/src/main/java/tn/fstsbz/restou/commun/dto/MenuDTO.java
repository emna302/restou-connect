package tn.fstsbz.restou.commun.dto;

import java.io.Serializable;

/**
 * Objet de transfert serialisable representant le menu du jour.
 */
public class MenuDTO implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String dateJour;
    private final String entree;
    private final String platPrincipal;
    private final String dessert;
    private final String horodatagePublication;

    public MenuDTO(String dateJour, String entree, String platPrincipal,
                   String dessert, String horodatagePublication) {
        this.dateJour = dateJour;
        this.entree = entree;
        this.platPrincipal = platPrincipal;
        this.dessert = dessert;
        this.horodatagePublication = horodatagePublication;
    }

    public String getDateJour() { return dateJour; }
    public String getEntree() { return entree; }
    public String getPlatPrincipal() { return platPrincipal; }
    public String getDessert() { return dessert; }
    public String getHorodatagePublication() { return horodatagePublication; }

    @Override
    public String toString() {
        return String.format("Menu[%s] Entree: %s | Plat: %s | Dessert: %s (publie a %s)",
                dateJour, entree, platPrincipal, dessert, horodatagePublication);
    }
}
