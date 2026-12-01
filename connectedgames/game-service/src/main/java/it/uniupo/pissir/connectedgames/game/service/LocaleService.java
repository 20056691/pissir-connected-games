package it.uniupo.pissir.connectedgames.game.service;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.NotFoundResponse;
import it.uniupo.pissir.connectedgames.game.dao.LocaleDAO;
import it.uniupo.pissir.connectedgames.game.model.Locale;

import java.sql.SQLException;
import java.util.List;
import java.util.Set;

/** Registrazione e ciclo di vita dei locali (UC-06). */
public class LocaleService {

    private static final String ATTIVO = "ATTIVO";
    private static final Set<String> STATI = Set.of(ATTIVO, "DISMESSO");

    private final LocaleDAO localeDAO;

    public LocaleService(LocaleDAO localeDAO) {
        this.localeDAO = localeDAO;
    }

    /** Registra un locale già attivo, con il suo amministratore di locale. */
    public Locale createLocale(Locale locale) throws SQLException {
        locale.setStato(ATTIVO);
        validate(locale);
        return localeDAO.save(locale);
    }

    public Locale getLocale(long id) throws SQLException {
        return localeDAO.findById(id)
                .orElseThrow(() -> new NotFoundResponse("Locale " + id + " non trovato."));
    }

    /** Tutti i locali, dismessi compresi; la visibilità la applica il controller (metodo aggiunto rispetto al diagramma). */
    public List<Locale> getLocales() throws SQLException {
        return localeDAO.findAll();
    }

    /**
     * Applica i campi valorizzati di {@code locale}. Con lo stato {@code DISMESSO} i giochi del
     * locale non sono più utilizzabili, ma lo storico resta consultabile.
     */
    public Locale updateLocale(long id, Locale locale) throws SQLException {
        Locale current = getLocale(id);
        if (locale.getNome() != null) {
            current.setNome(locale.getNome());
        }
        if (locale.getIndirizzo() != null) {
            current.setIndirizzo(locale.getIndirizzo());
        }
        if (locale.getTipo() != null) {
            current.setTipo(locale.getTipo());
        }
        if (locale.getStato() != null) {
            current.setStato(locale.getStato());
        }
        if (locale.getAdminId() != null) {
            current.setAdminId(locale.getAdminId());
        }
        if (locale.getArea() != null) {
            current.setArea(locale.getArea());
        }
        validate(current);
        localeDAO.update(current);
        return current;
    }

    private static void validate(Locale locale) {
        locale.setNome(required(locale.getNome(), "nome", 100));
        locale.setIndirizzo(required(locale.getIndirizzo(), "indirizzo", 255));
        if (locale.getTipo() == null) {
            throw new BadRequestResponse("Il campo tipo è obbligatorio.");
        }
        if (!STATI.contains(locale.getStato())) {
            throw new BadRequestResponse("Stato del locale non valido: ammessi ATTIVO e DISMESSO.");
        }
        if (locale.getAdminId() == null || locale.getAdminId() <= 0) {
            throw new BadRequestResponse("Il campo adminId è obbligatorio: il locale deve avere un amministratore.");
        }
        // Area facoltativa: una stringa vuota la rimuove.
        if (locale.getArea() != null) {
            String area = locale.getArea().trim();
            if (area.length() > 100) {
                throw new BadRequestResponse("Il campo area supera i 100 caratteri.");
            }
            locale.setArea(area.isEmpty() ? null : area);
        }
    }

    private static String required(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new BadRequestResponse("Il campo " + field + " è obbligatorio.");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BadRequestResponse("Il campo " + field + " supera i " + maxLength + " caratteri.");
        }
        return trimmed;
    }
}
