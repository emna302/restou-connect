package tn.fstsbz.restou.commun.exception;

/** Exception metier levee lorsqu'une carte demandee n'existe pas. */
public class CarteIntrouvableException extends Exception {
    private static final long serialVersionUID = 1L;

    public CarteIntrouvableException(String idCarte) {
        super("Carte introuvable : " + idCarte);
    }
}
