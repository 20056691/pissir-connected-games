-- Schema del database dello User Service (PostgreSQL).
-- Eseguito da docker compose alla prima creazione del volume; altrimenti:
--   psql -U pissir -d user_service -f db/01-user-service.sql

-- Utenti: ruolo NULL per i giocatori (Player), valorizzato per gli amministratori (Admin).
-- statistiche_visibili: preferenza di visibilità delle statistiche agli altri utenti (UC-33, UC-36).
CREATE TABLE IF NOT EXISTS utente (
    id            BIGSERIAL     PRIMARY KEY,
    username      VARCHAR(30)   NOT NULL,
    email         VARCHAR(254)  NOT NULL,
    password_hash VARCHAR(60),
    nome          VARCHAR(100),
    bio           VARCHAR(1000),
    foto_profilo  VARCHAR(500),
    stato         VARCHAR(20)   NOT NULL DEFAULT 'IN_ATTESA',
    ruolo         VARCHAR(20),
    statistiche_visibili BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT utente_stato_ck CHECK (stato IN ('IN_ATTESA', 'ATTIVO', 'SOSPESO', 'DISABILITATO')),
    CONSTRAINT utente_ruolo_ck CHECK (ruolo IS NULL OR ruolo IN ('LOCALE', 'GIOCO', 'PIATTAFORMA'))
);

-- Unicità di e-mail e nickname senza distinzione fra maiuscole e minuscole.
CREATE UNIQUE INDEX IF NOT EXISTS utente_email_uk ON utente (lower(email));
CREATE UNIQUE INDEX IF NOT EXISTS utente_username_uk ON utente (lower(username));

-- Sessioni aperte con il login (Session).
CREATE TABLE IF NOT EXISTS sessione (
    id        BIGSERIAL    PRIMARY KEY,
    token     TEXT         NOT NULL UNIQUE,
    user_id   BIGINT       NOT NULL REFERENCES utente (id) ON DELETE CASCADE,
    scadenza  TIMESTAMPTZ  NOT NULL
);

CREATE INDEX IF NOT EXISTS sessione_user_idx ON sessione (user_id);

-- Identità presso i provider esterni (IdentitaEsterna).
CREATE TABLE IF NOT EXISTS identita_esterna (
    id                BIGSERIAL     PRIMARY KEY,
    user_id           BIGINT        NOT NULL REFERENCES utente (id) ON DELETE CASCADE,
    provider          VARCHAR(50)   NOT NULL,
    subject           VARCHAR(255)  NOT NULL,
    email             VARCHAR(254)  NOT NULL,
    data_collegamento TIMESTAMPTZ   NOT NULL,
    CONSTRAINT identita_esterna_uk UNIQUE (provider, subject)
);

CREATE INDEX IF NOT EXISTS identita_esterna_user_idx ON identita_esterna (user_id);

-- Squadre (Squadra).
CREATE TABLE IF NOT EXISTS squadra (
    id    BIGSERIAL    PRIMARY KEY,
    nome  VARCHAR(50)  NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS squadra_nome_uk ON squadra (lower(nome));

-- Composizione della squadra (Squadra.playerIds): posizione 0 è il capitano.
CREATE TABLE IF NOT EXISTS squadra_giocatore (
    squadra_id  BIGINT   NOT NULL REFERENCES squadra (id) ON DELETE CASCADE,
    user_id     BIGINT   NOT NULL REFERENCES utente (id),
    posizione   INTEGER  NOT NULL,
    PRIMARY KEY (squadra_id, user_id)
);
