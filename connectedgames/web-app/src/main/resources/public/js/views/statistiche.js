// Statistiche personali, leaderboard, statistiche del locale e globali (UC-33 → UC-36).
import { get, post, qs } from '../api.js';
import {
  alClic, alInvio, attivaPeriodo, avviso, badge, campoPeriodo, caricamento, dataOra, html, leggiPeriodo, mostra,
  numero, opzioni, vuoto,
} from '../ui.js';

const NOMI_INDICATORI = {
  PARTITE_GIOCATE: 'Partite giocate', PUNTEGGIO_MEDIO: 'Punteggio medio', UTILIZZO_GIOCO: 'Utilizzo dei giochi',
  PERCENTUALE_VITTORIE: 'Vittorie',
};

function indicatore(valore, etichetta, variazione) {
  const segno = variazione > 0 ? 'su' : variazione < 0 ? 'giu' : '';
  return html`<div class="indicatore"><div class="valore">${valore}</div><div class="etichetta">${etichetta}</div>
    ${variazione !== undefined && variazione !== null ? html`<div class="variazione ${segno}">
      ${variazione > 0 ? '▲' : variazione < 0 ? '▼' : '='} ${numero(Math.abs(variazione) * 100, 1)}% rispetto al periodo precedente</div>` : ''}</div>`;
}

function valoreIndicatore(nome, valore) {
  return nome === 'UTILIZZO_GIOCO' ? `${numero(valore * 100, 1)}%` : numero(valore, nome === 'PARTITE_GIOCATE' ? 0 : 2);
}

export async function statistiche(vista, s) {
  mostra(vista, caricamento());
  const [elencoTipologie, elencoLocali] = await Promise.all([get('/game-types'), get('/locales')]);
  const tipologie = opzioni(elencoTipologie, (t) => t.gameTypeId, (t) => t.nome, '');
  const miei = elencoLocali.filter((l) => s.role === 'LOCALE' && l.adminId === s.id);
  const giocatore = !s.role;

  mostra(vista, html`
    <div class="testata"><div><h1>Statistiche</h1>
      <p class="sottotitolo">Calcolate dalle partite terminate; si aggiornano a ogni ricalcolo periodico.</p></div></div>
    ${giocatore ? html`<div class="carta"><h2>Le mie statistiche</h2>
      <form class="modulo in-riga" data-modulo="personali">
        <label>Tipologia <select name="gameTypeId"><option value="">Tutte</option>${tipologie}</select></label>
        ${campoPeriodo('personali')}
        <label>Squadra <input name="teamId" type="number" min="1" placeholder="Codice (facoltativo)"></label>
        <button class="primario" type="submit">Mostra</button>
      </form><div data-risultato="personali"></div></div>` : ''}
    ${miei.length ? html`<div class="carta"><h2>I miei locali</h2>
      <form class="modulo in-riga" data-modulo="locale">
        <label>Locale <select name="localeId">${opzioni(miei, (l) => l.localeId, (l) => l.nome, '')}</select></label>
        <label>Mese <input name="period" type="month" value="${new Date().toISOString().slice(0, 7)}"></label>
        <button class="primario" type="submit">Mostra</button>
      </form><div data-risultato="locale"></div></div>` : ''}
    ${s.role === 'PIATTAFORMA' ? html`<div class="carta"><div class="carta-testa"><h2>Statistiche della piattaforma</h2>
        <button type="button" data-azione="ricalcola">Ricalcola adesso</button></div>
      <form class="modulo in-riga" data-modulo="globali">
        <label>Tipologia <select name="gameTypeId"><option value="">Tutte</option>${tipologie}</select></label>
        ${campoPeriodo('globali')}
        <label>Area <input name="area" placeholder="Es. Piemonte"></label>
        <button class="primario" type="submit">Mostra</button>
      </form><div data-risultato="globali"></div></div>` : ''}
    <div class="carta"><h2>Leaderboard</h2>
      <form class="modulo in-riga" data-modulo="classifica">
        <label>Tipologia <select name="gameTypeId"><option value="">Tutte</option>${tipologie}</select></label>
        ${campoPeriodo('classifica')}
        <label>Area <input name="area" placeholder="Es. Piemonte"></label>
        <button class="primario" type="submit">Mostra</button>
      </form><div data-risultato="classifica"></div></div>`);

  const risultato = (nome) => vista.querySelector(`[data-risultato="${nome}"]`);
  ['personali', 'globali', 'classifica'].forEach((nome) => {
    if (vista.querySelector(`[data-periodo="${nome}"]`)) attivaPeriodo(vista, nome);
  });

  const azioni = {
    personali: async (dati) => {
      const filtri = qs({ gameTypeId: dati.gameTypeId, period: leggiPeriodo(dati, 'personali'), teamId: dati.teamId });
      try {
        const r = await get(`/statistics/players/${s.id}${filtri}`);
        mostra(risultato('personali'), html`<div class="indicatori">
          ${indicatore(numero(r.totalMatches), 'Partite giocate')}
          ${indicatore(numero(r.wins), 'Vittorie')}
          ${indicatore(`${numero(r.winRate, 1)}%`, 'Percentuale di vittorie')}
          ${indicatore(numero(r.averageScore, 2), 'Punteggio medio')}</div>`);
      } catch (e) {
        if (e.status !== 404) throw e;
        mostra(risultato('personali'), vuoto(e.message));
      }
    },
    locale: async (dati) => {
      const r = await get(`/statistics/locales/${dati.localeId}${qs({ period: dati.period })}`);
      const voci = Object.entries(r.metrics || {});
      mostra(risultato('locale'), html`
        <p>Periodo <b>${r.period}</b> · dati ${badge(r.dataStatus)}</p>
        ${r.dataStatus === 'PARZIALI' ? html`<div class="nota attenzione">Un edge del locale è offline: alcune partite
          potrebbero non essere ancora sincronizzate.</div>` : ''}
        ${voci.length ? html`<div class="indicatori">${voci.map(([nome, valore]) => indicatore(valoreIndicatore(nome, valore),
          NOMI_INDICATORI[nome] || nome, (r.previousPeriodComparison || {})[nome]))}</div>` : vuoto('Nessuna partita nel periodo.')}`);
    },
    globali: async (dati) => {
      const r = await get(`/statistics/global${qs({ gameTypeId: dati.gameTypeId, period: leggiPeriodo(dati, 'globali'), area: dati.area })}`);
      const voci = Object.entries(r.metrics || {});
      mostra(risultato('globali'), html`
        <p class="tenue">Ultimo calcolo: ${r.lastCalculatedAt ? dataOra(r.lastCalculatedAt) : 'mai'}</p>
        ${voci.length ? html`<div class="indicatori">${voci.map(([nome, valore]) =>
          indicatore(valoreIndicatore(nome, valore), NOMI_INDICATORI[nome] || nome))}</div>` : vuoto('Nessun dato per questo ambito.')}`);
    },
    classifica: async (dati) => {
      const r = await get(`/statistics/leaderboard${qs({ gameTypeId: dati.gameTypeId, period: leggiPeriodo(dati, 'classifica'), area: dati.area })}`);
      const voci = r.entries || [];
      mostra(risultato('classifica'), voci.length ? html`<table>
        <tr><th>Posizione</th><th>Giocatore</th><th>Indice</th></tr>
        ${voci.map((v) => html`<tr class="${v.playerId === s.id ? 'evidenziata' : ''}"><td>${v.position}</td>
          <td>${v.playerName}${v.playerId === s.id ? ' (tu)' : ''}</td><td>${numero(v.score, 2)}</td></tr>`)}</table>`
        : vuoto('Graduatoria vuota: servono giocatori con abbastanza partite in questo ambito.'));
    },
  };
  vista.querySelectorAll('[data-modulo]').forEach((modulo) => alInvio(modulo, azioni[modulo.dataset.modulo]));
  alClic(vista, {
    ricalcola: async () => {
      await post('/statistics/recalculate');
      avviso('Statistiche ricalcolate.');
    },
  });
  vista.querySelectorAll('[data-modulo]').forEach((modulo) => modulo.requestSubmit());
}
