-- Schema del database dello Statistics Service (PostgreSQL).
-- Eseguito da docker compose alla prima creazione del volume; altrimenti:
--   psql -U pissir -d postgres -f db/06-statistics-service.sql

CREATE DATABASE statistics_service;
\connect statistics_service

-- Aggregati mensili (Statistica), ricalcolati per intero dalle partite terminate del Match Service.
-- Una riga è di un giocatore (player_id), di una squadra (team_id) oppure di un gioco del locale
-- (game_id); periodo_riferimento è il mese AAAA-MM. player_id, team_id, locale_id e game_id
-- appartengono ad altri servizi: nessun vincolo fra database.
CREATE TABLE IF NOT EXISTS statistica (
    id                   BIGSERIAL         PRIMARY KEY,
    player_id            BIGINT,
    team_id              BIGINT,
    locale_id            BIGINT            NOT NULL,
    game_id              BIGINT,
    game_type_id         BIGINT            NOT NULL,
    tipo                 VARCHAR(25)       NOT NULL,
    valore               DOUBLE PRECISION  NOT NULL,
    periodo_riferimento  VARCHAR(7)        NOT NULL,
    CONSTRAINT statistica_tipo_ck
        CHECK (tipo IN ('PARTITE_GIOCATE', 'PERCENTUALE_VITTORIE', 'PUNTEGGIO_MEDIO', 'UTILIZZO_GIOCO')),
    CONSTRAINT statistica_soggetto_ck CHECK (num_nonnulls(player_id, team_id, game_id) = 1)
);

CREATE INDEX IF NOT EXISTS statistica_player_idx ON statistica (player_id);
CREATE INDEX IF NOT EXISTS statistica_team_idx ON statistica (team_id);
CREATE INDEX IF NOT EXISTS statistica_locale_idx ON statistica (locale_id);
CREATE INDEX IF NOT EXISTS statistica_game_type_idx ON statistica (game_type_id);

-- Istante dell'ultimo ricalcolo completato (una sola riga, UC-35).
CREATE TABLE IF NOT EXISTS ultimo_calcolo (
    id            SMALLINT     PRIMARY KEY DEFAULT 1,
    calcolato_il  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ultimo_calcolo_riga_ck CHECK (id = 1)
);
