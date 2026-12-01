-- Schema del database del Match Service (PostgreSQL).
-- Eseguito da docker compose alla prima creazione del volume; altrimenti:
--   psql -U pissir -d postgres -f db/03-match-service.sql

CREATE DATABASE match_service;
\connect match_service

-- Partite (Partita). game_id e incontro_id appartengono ad altri servizi: nessun vincolo fra database.
-- regolamento e regolamento_versione sono la copia congelata all'avvio (UC-19, passo 4).
CREATE TABLE IF NOT EXISTS partita (
    id                    BIGSERIAL     PRIMARY KEY,
    game_id               BIGINT        NOT NULL,
    incontro_id           BIGINT,
    modalita              VARCHAR(12)   NOT NULL,
    data_ora              TIMESTAMPTZ   NOT NULL,
    durata                INTEGER,
    risultato             VARCHAR(100),
    stato                 VARCHAR(12)   NOT NULL,
    regolamento_versione  INTEGER       NOT NULL,
    regolamento           TEXT          NOT NULL,
    CONSTRAINT partita_modalita_ck CHECK (modalita IN ('INDIVIDUALE', 'SQUADRE')),
    CONSTRAINT partita_stato_ck CHECK (stato IN ('CREATA', 'IN_CORSO', 'SOSPESA', 'TERMINATA', 'ANNULLATA'))
);

-- Al massimo una partita in corso o sospesa per gioco: è il controllo "gioco occupato".
CREATE UNIQUE INDEX IF NOT EXISTS partita_gioco_attivo_uk ON partita (game_id) WHERE stato IN ('IN_CORSO', 'SOSPESA');
CREATE INDEX IF NOT EXISTS partita_game_idx ON partita (game_id);
-- Un gioco non ospita due partite iniziate nello stesso istante: riconosce le partite offline già sincronizzate (UC-39).
CREATE UNIQUE INDEX IF NOT EXISTS partita_gioco_inizio_uk ON partita (game_id, data_ora);
CREATE INDEX IF NOT EXISTS partita_incontro_idx ON partita (incontro_id);

-- Contendenti (PartecipantePartita): posizione 1, 2, ... è la postazione; participant_id NULL = ospite.
CREATE TABLE IF NOT EXISTS partecipante_partita (
    id              BIGSERIAL    PRIMARY KEY,
    match_id        BIGINT       NOT NULL REFERENCES partita (id) ON DELETE CASCADE,
    posizione       INTEGER      NOT NULL,
    participant_id  BIGINT,
    punteggio       INTEGER,
    esito           VARCHAR(10),
    CONSTRAINT partecipante_posizione_uk UNIQUE (match_id, posizione),
    CONSTRAINT partecipante_esito_ck CHECK (esito IS NULL OR esito IN ('VITTORIA', 'SCONFITTA', 'PAREGGIO'))
);

-- Composizione congelata del contendente (PartecipantePartita.playerIds), nell'ordine originale.
CREATE TABLE IF NOT EXISTS partecipante_giocatore (
    partecipante_id  BIGINT   NOT NULL REFERENCES partecipante_partita (id) ON DELETE CASCADE,
    ordine           INTEGER  NOT NULL,
    player_id        BIGINT   NOT NULL,
    PRIMARY KEY (partecipante_id, player_id)
);

CREATE INDEX IF NOT EXISTS partecipante_giocatore_player_idx ON partecipante_giocatore (player_id);

-- Eventi della partita (EventoPartita). Gli eventi registrati dal server (sospensione, ripresa,
-- correzione, termine, annullamento) non hanno edge_id né sequence_number.
CREATE TABLE IF NOT EXISTS evento_partita (
    id               BIGSERIAL     PRIMARY KEY,
    match_id         BIGINT        NOT NULL REFERENCES partita (id),
    edge_id          BIGINT,
    istante          TIMESTAMPTZ   NOT NULL,
    sequence_number  INTEGER,
    tipo             VARCHAR(50)   NOT NULL,
    valore           TEXT
);

-- Un numero di sequenza non può ripetersi nella stessa partita: è il controllo dei duplicati (UC-20).
CREATE UNIQUE INDEX IF NOT EXISTS evento_sequenza_uk ON evento_partita (match_id, sequence_number)
    WHERE sequence_number IS NOT NULL;
CREATE INDEX IF NOT EXISTS evento_match_idx ON evento_partita (match_id, istante);
CREATE INDEX IF NOT EXISTS evento_tipo_idx ON evento_partita (tipo);
