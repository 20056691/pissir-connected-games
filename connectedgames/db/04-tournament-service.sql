-- Schema del database del Tournament Service (PostgreSQL).
-- Eseguito da docker compose alla prima creazione del volume; altrimenti:
--   psql -U pissir -d postgres -f db/04-tournament-service.sql

CREATE DATABASE tournament_service;
\connect tournament_service

-- Tornei (Torneo). game_type_id e i locali appartengono al Game Service: nessun vincolo fra database.
-- classifica è la classifica corrente in JSON, congelata alla chiusura (UC-31).
CREATE TABLE IF NOT EXISTS torneo (
    id                        BIGSERIAL     PRIMARY KEY,
    nome                      VARCHAR(100)  NOT NULL,
    game_type_id              BIGINT        NOT NULL,
    modalita                  VARCHAR(12)   NOT NULL,
    formato                   VARCHAR(30)   NOT NULL,
    registration_start        TIMESTAMPTZ   NOT NULL,
    registration_end          TIMESTAMPTZ   NOT NULL,
    data_inizio               TIMESTAMPTZ   NOT NULL,
    data_fine                 TIMESTAMPTZ   NOT NULL,
    scoring_criteria          VARCHAR(200)  NOT NULL,
    tiebreak_criteria         VARCHAR(200),
    stato                     VARCHAR(12)   NOT NULL,
    max_partecipanti          INTEGER,
    regolamento_versione      INTEGER       NOT NULL,
    classifica                TEXT,
    classifica_aggiornata_il  TIMESTAMPTZ,
    CONSTRAINT torneo_modalita_ck CHECK (modalita IN ('INDIVIDUALE', 'SQUADRE')),
    CONSTRAINT torneo_stato_ck CHECK (stato IN ('CREATO', 'APERTO', 'IN_CORSO', 'CONCLUSO', 'ANNULLATO'))
);

-- Locali partecipanti (Torneo.localeIds), nell'ordine indicato alla creazione.
CREATE TABLE IF NOT EXISTS torneo_locale (
    tournament_id  BIGINT   NOT NULL REFERENCES torneo (id) ON DELETE CASCADE,
    ordine         INTEGER  NOT NULL,
    locale_id      BIGINT   NOT NULL,
    PRIMARY KEY (tournament_id, locale_id)
);

-- Incontri del calendario (IncontroProgrammato).
CREATE TABLE IF NOT EXISTS incontro_programmato (
    id             BIGSERIAL    PRIMARY KEY,
    tournament_id  BIGINT       NOT NULL REFERENCES torneo (id),
    locale_id      BIGINT       NOT NULL,
    data_ora       TIMESTAMPTZ  NOT NULL,
    stato          VARCHAR(12)  NOT NULL,
    CONSTRAINT incontro_stato_ck CHECK (stato IN ('PROGRAMMATO', 'IN_CORSO', 'DISPUTATO', 'FORFAIT', 'ANNULLATO'))
);

CREATE INDEX IF NOT EXISTS incontro_tournament_idx ON incontro_programmato (tournament_id);

-- Contendenti dell'incontro (IncontroProgrammato.contenderIds): giocatori o squadre.
CREATE TABLE IF NOT EXISTS incontro_contendente (
    incontro_id   BIGINT   NOT NULL REFERENCES incontro_programmato (id) ON DELETE CASCADE,
    ordine        INTEGER  NOT NULL,
    contender_id  BIGINT   NOT NULL,
    PRIMARY KEY (incontro_id, contender_id)
);

-- Iscrizioni (IscrizioneTorneo): una per contendente e torneo; il ritiro non cancella la riga.
CREATE TABLE IF NOT EXISTS iscrizione_torneo (
    id                BIGSERIAL     PRIMARY KEY,
    tournament_id     BIGINT        NOT NULL REFERENCES torneo (id),
    participant_id    BIGINT        NOT NULL,
    participant_name  VARCHAR(100),
    tipo              VARCHAR(12)   NOT NULL,
    stato             VARCHAR(25)   NOT NULL,
    data_iscrizione   TIMESTAMPTZ   NOT NULL,
    CONSTRAINT iscrizione_uk UNIQUE (tournament_id, participant_id),
    CONSTRAINT iscrizione_tipo_ck CHECK (tipo IN ('INDIVIDUALE', 'SQUADRA')),
    CONSTRAINT iscrizione_stato_ck CHECK (stato IN ('ATTIVA', 'LISTA_ATTESA', 'IN_ATTESA_COMPLETAMENTO', 'RITIRATA'))
);
