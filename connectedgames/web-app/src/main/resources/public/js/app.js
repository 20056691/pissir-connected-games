// Avvio dell'applicazione: accesso, menu secondo il ruolo e navigazione fra le pagine (#/...).
import { RUOLI, aggiornaRuolo, chiudiSessione, post, sessione } from './api.js';
import { avviso, html, mostra, vuoto } from './ui.js';
import { accesso } from './views/accesso.js';
import { giochi } from './views/giochi.js';
import { partite, partita } from './views/partite.js';
import { tornei, torneo } from './views/tornei.js';
import { statistiche } from './views/statistiche.js';
import { profilo } from './views/profilo.js';
import { locali, locale } from './views/locali.js';
import { tipologie, tipologia } from './views/tipologie.js';
import { utenti } from './views/utenti.js';
import { dispositivi } from './views/edge.js';

const MENU = {
  giocatore: [
    ['#/giochi', 'Giochi'], ['#/partite', 'Le mie partite'], ['#/tornei', 'Tornei'],
    ['#/statistiche', 'Statistiche'], ['#/profilo', 'Profilo e squadre'],
  ],
  LOCALE: [
    ['#/locali', 'I miei locali'], ['#/partite', 'Partite'], ['#/tornei', 'Tornei'],
    ['#/statistiche', 'Statistiche'], ['#/profilo', 'Profilo'],
  ],
  GIOCO: [['#/tipologie', 'Tipologie di gioco'], ['#/giochi', 'Giochi installati'], ['#/profilo', 'Profilo']],
  PIATTAFORMA: [
    ['#/utenti', 'Utenti'], ['#/locali', 'Locali'], ['#/edge', 'Dispositivi edge'], ['#/tornei', 'Tornei'],
    ['#/partite', 'Partite'], ['#/statistiche', 'Statistiche'], ['#/profilo', 'Profilo'],
  ],
};

const PAGINE = [
  [/^#\/giochi$/, giochi],
  [/^#\/partite$/, partite],
  [/^#\/partite\/(\d+)$/, partita],
  [/^#\/tornei$/, tornei],
  [/^#\/tornei\/(\d+)$/, torneo],
  [/^#\/statistiche$/, statistiche],
  [/^#\/profilo$/, profilo],
  [/^#\/locali$/, locali],
  [/^#\/locali\/(\d+)$/, locale],
  [/^#\/tipologie$/, tipologie],
  [/^#\/tipologie\/(\d+)$/, tipologia],
  [/^#\/utenti$/, utenti],
  [/^#\/edge$/, dispositivi],
];

const menuDi = (s) => MENU[s.role] || MENU.giocatore;

let pulizia = null;
let giro = 0;

function guscio(app, s) {
  mostra(app, html`
    <div class="guscio">
      <header class="intestazione">
        <a class="marchio" href="#/">Connected Games</a>
        <span class="spazio"></span>
        <div class="utente">
          <span><span class="nome">${s.username}</span>
            <span class="tenue">· ${s.role ? RUOLI[s.role] : `Giocatore, codice ${s.id}`}</span></span>
          <button class="piccolo" type="button" data-esci>Esci</button>
        </div>
      </header>
      <nav class="menu">${menuDi(s).map(([indirizzo, testo]) => html`<a href="${indirizzo}">${testo}</a>`)}</nav>
      <main></main>
    </div>`);
  app.querySelector('[data-esci]').addEventListener('click', async () => {
    try { await post('/auth/logout'); } catch { /* la sessione si chiude comunque */ }
    chiudiSessione();
    app.replaceChildren();
    history.replaceState(null, '', location.pathname);
    aggiorna();
  });
}

async function aggiorna() {
  const mio = ++giro;
  if (pulizia) { pulizia(); pulizia = null; }
  const app = document.getElementById('app');
  const s = sessione();
  if (!s) {
    accesso(app, () => {
      const nuova = sessione();
      if (location.hash === menuDi(nuova)[0][0]) aggiorna(); else location.hash = menuDi(nuova)[0][0];
    });
    return;
  }
  controllaRuolo();
  const pagina = PAGINE.find(([schema]) => schema.test(location.hash));
  if (!pagina) {
    location.replace(menuDi(s)[0][0]);
    return;
  }
  if (!app.querySelector('.guscio')) guscio(app, s);
  app.querySelectorAll('.menu a').forEach((a) => {
    a.classList.toggle('attivo', location.hash === a.getAttribute('href')
      || location.hash.startsWith(a.getAttribute('href') + '/'));
  });
  const main = app.querySelector('main');
  const vista = document.createElement('div');
  vista.className = 'vista';
  main.replaceChildren(vista);
  try {
    const parametri = location.hash.match(pagina[0]).slice(1).map(Number);
    const fine = await pagina[1](vista, s, ...parametri);
    if (mio === giro) pulizia = fine || null; else if (fine) fine();
  } catch (e) {
    if (mio === giro) mostra(vista, vuoto(e.message || 'Errore imprevisto.'));
  }
}

/**
 * Ruolo cambiato dall'amministratore di piattaforma (UC-05): il token viene rinnovato e menu e
 * intestazione si ricostruiscono, senza un nuovo accesso. Si controlla a ogni cambio di pagina, ogni
 * 30 secondi e quando si torna sulla scheda del browser.
 */
async function controllaRuolo() {
  let nuova;
  try {
    nuova = await aggiornaRuolo();
  } catch {
    return; // servizio non raggiungibile o sessione chiusa (un 401 riporta già all'accesso)
  }
  if (!nuova) return;
  document.getElementById('app').replaceChildren();
  avviso(nuova.role ? `Il tuo ruolo ora è: ${RUOLI[nuova.role]}.` : 'Il tuo ruolo ora è: Giocatore.');
  const inizio = menuDi(nuova)[0][0];
  if (location.hash === inizio) aggiorna(); else location.hash = inizio;
}

setInterval(controllaRuolo, 30000);
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') controllaRuolo();
});
window.addEventListener('hashchange', aggiorna);
window.addEventListener('cg:uscita', () => {
  document.getElementById('app').replaceChildren();
  aggiorna();
});
aggiorna();
