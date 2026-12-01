package it.uniupo.pissir.connectedgames.tournament.model;

/** Stati dell'incontro programmato: FORFAIT è vinto a tavolino, ANNULLATO è escluso dalla classifica. */
public enum MatchScheduleState {
    PROGRAMMATO,
    IN_CORSO,
    DISPUTATO,
    FORFAIT,
    ANNULLATO
}
