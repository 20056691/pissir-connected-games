package it.uniupo.pissir.connectedgames.tournament.model;

/** Stati del torneo; ANNULLATO è aggiunto rispetto al diagramma (iscritti insufficienti, UC-26 e UC-28). */
public enum TournamentState {
    CREATO,
    APERTO,
    IN_CORSO,
    CONCLUSO,
    ANNULLATO
}
