package it.uniupo.pissir.connectedgames.game.dto.gametype;

public record CreateGameTypeRequest(String nome, String descrizione, Integer numeroContendenti, String regolamento) {
}
