-- Schema del database del Game Service (PostgreSQL).
-- Eseguito da docker compose alla prima creazione del volume; altrimenti:
--   psql -U pissir -d postgres -f db/02-game-service.sql

CREATE DATABASE game_service;
\connect game_service

-- Locali (Locale). admin_id è un utente dello User Service: nessun vincolo fra database diversi.
-- area (città o regione) filtra statistiche globali e leaderboard (UC-35, UC-36).
CREATE TABLE IF NOT EXISTS locale (
    id         BIGSERIAL     PRIMARY KEY,
    nome       VARCHAR(100)  NOT NULL,
    indirizzo  VARCHAR(255)  NOT NULL,
    tipo       VARCHAR(10)   NOT NULL,
    stato      VARCHAR(10)   NOT NULL DEFAULT 'ATTIVO',
    admin_id   BIGINT        NOT NULL,
    area       VARCHAR(100),
    CONSTRAINT locale_tipo_ck CHECK (tipo IN ('PUBBLICO', 'PRIVATO')),
    CONSTRAINT locale_stato_ck CHECK (stato IN ('ATTIVO', 'DISMESSO'))
);

-- Tipologie di gioco (TipoGioco): regolamento e versione_regolamento sono quelli correnti.
CREATE TABLE IF NOT EXISTS tipo_gioco (
    id                    BIGSERIAL      PRIMARY KEY,
    nome                  VARCHAR(100)   NOT NULL,
    descrizione           VARCHAR(1000),
    numero_contendenti    INTEGER        NOT NULL,
    regolamento           TEXT,
    versione_regolamento  INTEGER,
    CONSTRAINT tipo_gioco_contendenti_ck CHECK (numero_contendenti >= 1)
);

-- Versioni pubblicate del regolamento: si inseriscono e non si modificano mai (UC-10).
CREATE TABLE IF NOT EXISTS regolamento (
    game_type_id   BIGINT       NOT NULL REFERENCES tipo_gioco (id),
    versione       INTEGER      NOT NULL,
    contenuto      TEXT         NOT NULL,
    pubblicato_il  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (game_type_id, versione)
);

-- Sensori e attuatori previsti dalla tipologia (TipoGioco.sensori, TipoGioco.attuatori).
CREATE TABLE IF NOT EXISTS sensore (
    id            BIGSERIAL     PRIMARY KEY,
    game_type_id  BIGINT        NOT NULL REFERENCES tipo_gioco (id) ON DELETE CASCADE,
    tipo          VARCHAR(50)   NOT NULL,
    stato         VARCHAR(20),
    descrizione   VARCHAR(500),
    emulato       BOOLEAN       NOT NULL DEFAULT FALSE,
    obbligatorio  BOOLEAN       NOT NULL DEFAULT FALSE
);

CREATE INDEX IF NOT EXISTS sensore_game_type_idx ON sensore (game_type_id);

CREATE TABLE IF NOT EXISTS attuatore (
    id            BIGSERIAL     PRIMARY KEY,
    game_type_id  BIGINT        NOT NULL REFERENCES tipo_gioco (id) ON DELETE CASCADE,
    tipo          VARCHAR(50)   NOT NULL,
    stato         VARCHAR(20),
    descrizione   VARCHAR(500),
    emulato       BOOLEAN       NOT NULL DEFAULT FALSE
);

CREATE INDEX IF NOT EXISTS attuatore_game_type_idx ON attuatore (game_type_id);

-- Giochi installati (GiocoInstallato). edge_id è un dispositivo dell'Edge Service.
CREATE TABLE IF NOT EXISTS gioco_installato (
    id                 BIGSERIAL      PRIMARY KEY,
    nome               VARCHAR(100)   NOT NULL,
    codice             VARCHAR(30)    NOT NULL,
    label              VARCHAR(100)   NOT NULL,
    stato              VARCHAR(20)    NOT NULL,
    game_type_id       BIGINT         NOT NULL REFERENCES tipo_gioco (id),
    locale_id          BIGINT         NOT NULL REFERENCES locale (id),
    edge_id            BIGINT         NOT NULL,
    configurazione     TEXT,
    contenuto_display  VARCHAR(2048),
    CONSTRAINT gioco_stato_ck CHECK (stato IN ('DISPONIBILE', 'OCCUPATO', 'MANUTENZIONE', 'FUORI_SERVIZIO', 'DISMESSO'))
);

-- Codice ed etichetta univoci nel locale fra i giochi non dismessi (UC-11).
CREATE UNIQUE INDEX IF NOT EXISTS gioco_codice_uk ON gioco_installato (locale_id, lower(codice)) WHERE stato <> 'DISMESSO';
CREATE UNIQUE INDEX IF NOT EXISTS gioco_label_uk ON gioco_installato (locale_id, lower(label)) WHERE stato <> 'DISMESSO';
CREATE INDEX IF NOT EXISTS gioco_stato_idx ON gioco_installato (stato);
