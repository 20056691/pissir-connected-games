@echo off
rem Avvia un dispositivo edge e l'emulatore dei suoi sensori e display, ognuno nella sua finestra.
rem Uso:  avvia-edge.cmd EDGE_ID LOCALE_ID [GAME_ID]
rem       (dati-di-prova.ps1 stampa alla fine il comando già completo, es. avvia-edge.cmd 901 1 2)
rem Prerequisiti: docker compose up -d (broker 1883 e 1884), mvn package, servizi avviati.
cd /d "%~dp0"

if "%~2"=="" (
    echo Uso: avvia-edge.cmd EDGE_ID LOCALE_ID [GAME_ID]
    exit /b 1
)
if not exist "edge-device\target\edge-device.jar" (
    echo Manca edge-device\target\edge-device.jar: esegui prima "mvn package" nella cartella connectedgames.
    exit /b 1
)

start "edge %~1" cmd /k "set EDGE_ID=%~1&& set LOCALE_ID=%~2&& java -jar edge-device\target\edge-device.jar"
rem Un attimo di attesa: l'emulatore legge i giochi dalle viste che l'edge pubblica appena configurato.
timeout /t 3 /nobreak >nul
start "emulatore sensori e display" cmd /k "set GAME_ID=%~3&& java -cp edge-device\target\edge-device.jar it.uniupo.pissir.connectedgames.device.FieldEmulator"
