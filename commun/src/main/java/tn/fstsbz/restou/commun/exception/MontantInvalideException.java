package tn.fstsbz.restou.commun.exception;

/** Exception metier levee lorsqu'un montant ou identifiant fourni est invalide. */
public class MontantInvalideException extends Exception {
    private static final long serialVersionUID = 1L;

    public MontantInvalideException(String message) {
        super(message);
    }
}
