-- Schema del database dell'Edge Service (PostgreSQL).
-- Eseguito da docker compose alla prima creazione del volume; altrimenti:
--   psql -U pissir -d postgres -f db/05-edge-service.sql

CREATE DATABASE edge_service;
\connect edge_service

-- Dispositivi edge (EdgeDevice). L'identificativo è scelto in registrazione (RegisterEdgeRequest.edgeId);
-- locale_id appartiene al Game Service: nessun vincolo fra database.
CREATE TABLE IF NOT EXISTS edge_device (
    id                     BIGINT        PRIMARY KEY,
    locale_id              BIGINT        NOT NULL,
    stato                  VARCHAR(12)   NOT NULL,
    modalita_offline       BOOLEAN       NOT NULL DEFAULT FALSE,
    ultima_connessione     TIMESTAMPTZ,
    configuration_version  VARCHAR(50),
    CONSTRAINT edge_stato_ck CHECK (stato IN ('ONLINE', 'OFFLINE', 'DEGRADATO', 'GUASTO', 'REVOCATO'))
);

CREATE INDEX IF NOT EXISTS edge_locale_idx ON edge_device (locale_id);
