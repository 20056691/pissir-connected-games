// Locali (UC-06) e gestione dei giochi installati in un locale (UC-11, UC-12, UC-14, UC-15, UC-34).
import { del, get, patch, post, put, qs, riempiNomi } from '../api.js';
import {
  alClic, alInvio, avviso, badge, caricamento, etichetta, finestra, html, mostra, numero, opzioni, scelto, vuoto,
} from '../ui.js';

const STATI_RICHIEDIBILI = ['DISPONIBILE', 'MANUTENZIONE', 'FUORI_SERVIZIO'];
const pubblicata = (t) => t.versioneRegolamento != null && (t.sensors || []).some((x) => x.obbligatorio);

export async function locali(vista, s) {
  mostra(vista, caricamento());
  const piattaforma = s.role === 'PIATTAFORMA';
  let visibili = [];
  let gestori = [];

  async function disegna() {
    const [elenco, utentiElenco] = await Promise.all([get('/locales'), piattaforma ? get('/users') : Promise.resolve([])]);
    visibili = piattaforma ? elenco : elenco.filter((l) => l.adminId === s.id);
    gestori = utentiElenco.filter((u) => u.role === 'LOCALE');
    mostra(vista, html`
      <div class="testata"><div><h1>${piattaforma ? 'Locali' : 'I miei locali'}</h1>
        <p class="sottotitolo">${piattaforma ? 'I locali della piattaforma e i loro amministratori.'
          : 'Apri un locale per gestirne i giochi e vederne le statistiche.'}</p></div>
        ${piattaforma ? html`<button class="primario" type="button" data-azione="nuovo">Nuovo locale</button>` : ''}</div>
      ${visibili.length ? html`<div class="tabella-contenitore"><table>
        <tr><th>Nome</th><th>Indirizzo</th><th>Area</th><th>Tipo</th><th>Amministratore</th><th>Stato</th>${piattaforma ? html`<th></th>` : ''}</tr>
        ${visibili.map((l) => html`<tr class="cliccabile" data-azione="apri" data-id="${l.localeId}">
          <td><b>${l.nome}</b></td><td>${l.indirizzo}</td><td>${l.area || '–'}</td>
          <td>${l.tipo === 'PRIVATO' ? 'Privato' : 'Pubblico'}</td><td><span data-utente="${l.adminId}">${l.adminId}</span></td>
          <td>${badge(l.stato)}</td>
          ${piattaforma ? html`<td><button class="piccolo" type="button" data-azione="modifica" data-id="${l.localeId}">Modifica</button></td>` : ''}</tr>`)}
      </table></div>` : vuoto(piattaforma ? 'Nessun locale registrato.' : "Non amministri ancora nessun locale: chiedi all'amministratore di piattaforma.")}`);
    riempiNomi(vista);
  }

  function moduloLocale(titolo, l) {
    finestra(titolo, html`
      <form class="modulo">
        <label>Nome <input name="nome" required maxlength="100" value="${l ? l.nome : ''}"></label>
        <label>Indirizzo <input name="indirizzo" required maxlength="255" value="${l ? l.indirizzo : ''}"></label>
        <div class="due-colonne">
          <label>Area <input name="area" maxlength="100" placeholder="Città o regione" value="${l ? l.area || '' : ''}"></label>
          <label>Tipo <select name="tipo"><option value="PUBBLICO" ${scelto('PUBBLICO', l && l.tipo)}>Pubblico</option>
            <option value="PRIVATO" ${scelto('PRIVATO', l && l.tipo)}>Privato</option></select></label>
        </div>
        <label>Amministratore del locale <select name="adminId" required>
          ${opzioni(gestori, (u) => u.id, (u) => `${u.username} (${u.email})`, l ? l.adminId : '')}</select>
          ${gestori.length ? '' : html`<span class="aiuto">Nessun utente ha il ruolo di amministratore di locale:
            assegnalo prima dalla pagina Utenti.</span>`}</label>
        ${l ? html`<label>Stato <select name="stato"><option value="ATTIVO" ${scelto('ATTIVO', l.stato)}>Attivo</option>
          <option value="DISMESSO" ${scelto('DISMESSO', l.stato)}>Dismesso</option></select>
          <span class="aiuto">Un locale dismesso non è più utilizzabile, ma lo storico resta.</span></label>` : ''}
        <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
          <button class="primario" type="submit">Salva</button></div>
      </form>`, (corpo, chiudi) => {
      alInvio(corpo.querySelector('form'), async (dati) => {
        const dato = { nome: dati.nome, indirizzo: dati.indirizzo, tipo: dati.tipo, adminId: Number(dati.adminId), area: dati.area };
        if (l) await put(`/locales/${l.localeId}`, { ...dato, stato: dati.stato });
        else await post('/locales', { ...dato, area: dati.area || null });
        chiudi();
        avviso('Locale salvato.');
        await disegna();
      });
    });
  }

  alClic(vista, {
    apri: ({ id }) => { location.hash = `#/locali/${id}`; },
    nuovo: () => moduloLocale('Nuovo locale', null),
    modifica: ({ id }) => moduloLocale('Modifica il locale', visibili.find((l) => String(l.localeId) === id)),
  });
  await disegna();
}

export async function locale(vista, s, id) {
  mostra(vista, caricamento());
  const [l, elencoTipologie] = await Promise.all([get(`/locales/${id}`), get('/game-types')]);
  const tipologiePerId = new Map(elencoTipologie.map((t) => [t.gameTypeId, t]));
  const gestore = s.role === 'LOCALE' && l.adminId === s.id;

  async function disegna() {
    const giochiLocale = await get(`/games${qs({ localeId: id })}`);
    const statistiche = await get(`/statistics/locales/${id}`).catch(() => null);
    mostra(vista, html`
      <div class="testata"><div><a href="#/locali">← Locali</a><h1>${l.nome}</h1>
        <p class="sottotitolo">${l.indirizzo}${l.area ? ` · ${l.area}` : ''} · ${l.tipo === 'PRIVATO' ? 'Privato' : 'Pubblico'}</p></div>
        ${gestore ? html`<button class="primario" type="button" data-azione="installa">Installa un gioco</button>` : badge(l.stato)}</div>
      ${statistiche ? html`<div class="carta"><div class="carta-testa"><h2>Questo mese</h2>${badge(statistiche.dataStatus)}</div>
        <div class="indicatori">
          <div class="indicatore"><div class="valore">${numero((statistiche.metrics || {}).PARTITE_GIOCATE || 0)}</div><div class="etichetta">Partite giocate</div></div>
          <div class="indicatore"><div class="valore">${numero(((statistiche.metrics || {}).UTILIZZO_GIOCO || 0) * 100, 1)}%</div><div class="etichetta">Utilizzo dei giochi</div></div>
        </div></div>` : ''}
      <div class="carta"><h2>Giochi installati</h2>
        ${giochiLocale.length ? html`<div class="tabella-contenitore"><table>
          <tr><th>Etichetta</th><th>Codice</th><th>Tipologia</th><th>Edge</th><th>Stato</th>${gestore ? html`<th>Gestione</th>` : ''}</tr>
          ${giochiLocale.map((g) => {
            const t = tipologiePerId.get(g.gameTypeId);
            const display = t && (t.actuators || []).some((a) => String(a.tipo).toUpperCase() === 'DISPLAY');
            return html`<tr><td><b>${g.label}</b></td><td>${g.codice}</td><td>${g.nome}</td><td>${g.edgeId}</td><td>${badge(g.stato)}</td>
              ${gestore ? html`<td><div class="riga">
                <select data-stato-di="${g.gameId}" aria-label="Nuovo stato">
                  ${STATI_RICHIEDIBILI.map((st) => html`<option value="${st}" ${scelto(st, g.stato)}>${etichetta(st)}</option>`)}</select>
                <button class="piccolo" type="button" data-azione="stato" data-id="${g.gameId}">Applica</button>
                ${display ? html`<button class="piccolo" type="button" data-azione="contenuto" data-id="${g.gameId}">Display</button>` : ''}
                <button class="piccolo pericolo" type="button" data-azione="dismetti" data-id="${g.gameId}">Dismetti</button>
              </div></td>` : ''}</tr>`;
          })}</table></div>` : vuoto('Nessun gioco installato.')}
        ${gestore ? html`<p class="aiuto">Lo stato Occupato lo imposta l'edge durante le partite; se un gioco è occupato,
          un cambio di stato o la dismissione si applicano alla fine della partita.</p>` : ''}
      </div>`);
  }

  alClic(vista, {
    installa: () => {
      const idonee = elencoTipologie.filter(pubblicata);
      finestra('Installa un gioco', html`
        <form class="modulo">
          <label>Tipologia <select name="gameTypeId" required>${opzioni(idonee, (t) => t.gameTypeId, (t) => t.nome, '')}</select>
            <span class="aiuto">Solo tipologie pubblicate (con regolamento e almeno un sensore obbligatorio).</span></label>
          <div class="due-colonne">
            <label>Codice <input name="code" required maxlength="30" placeholder="BIL-01"></label>
            <label>Etichetta <input name="label" required maxlength="100" placeholder="Biliardino sala"></label>
          </div>
          <label>Codice dell'edge <input name="edgeId" type="number" min="1" required>
            <span class="aiuto">Il dispositivo edge del locale che coordinerà il gioco.</span></label>
          <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
            <button class="primario" type="submit">Installa</button></div>
        </form>`, (corpo, chiudi) => {
        alInvio(corpo.querySelector('form'), async (dati) => {
          await post('/games', { gameTypeId: Number(dati.gameTypeId), localeId: id, edgeId: dati.edgeId, code: dati.code, label: dati.label });
          chiudi();
          avviso('Gioco installato.');
          await disegna();
        });
      });
    },
    stato: async ({ id: gioco }) => {
      const stato = vista.querySelector(`[data-stato-di="${gioco}"]`).value;
      await patch(`/games/${gioco}/state`, { stato });
      avviso('Stato aggiornato.');
      await disegna();
    },
    contenuto: ({ id: gioco }) => finestra('Contenuto del display', html`
      <form class="modulo">
        <label>Testo o indirizzo di un'immagine o di un video <textarea name="content" required maxlength="2048"></textarea>
          <span class="aiuto">Formati ammessi per i file: png, jpg, jpeg, gif, mp4, webm. Compare sul display quando non si gioca.</span></label>
        <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
          <button class="primario" type="submit">Pubblica</button></div>
      </form>`, (corpo, chiudi) => {
      alInvio(corpo.querySelector('form'), async (dati) => {
        await post(`/games/${gioco}/contents`, { content: dati.content });
        chiudi();
        avviso("Contenuto inviato all'edge.");
      });
    }),
    dismetti: async ({ id: gioco }) => {
      if (!confirm('Dismettere il gioco? Non sarà più utilizzabile, ma lo storico resta.')) return;
      await del(`/games/${gioco}`);
      avviso('Gioco dismesso.');
      await disegna();
    },
  });
  await disegna();
}
