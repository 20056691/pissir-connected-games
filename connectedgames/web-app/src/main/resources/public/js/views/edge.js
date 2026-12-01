// Dispositivi edge: registrazione, credenziali, stato e revoca (UC-07, UC-40), per l'amministratore di piattaforma.
import { credenzialiEdge, del, get, post } from '../api.js';
import { alClic, alInvio, avviso, badge, caricamento, dataOra, finestra, html, mostra, opzioni, vuoto } from '../ui.js';

const MOTIVI = {
  DISPOSITIVO_COMPROMESSO: 'Dispositivo compromesso',
  SOSTITUZIONE_DISPOSITIVO: 'Dispositivo sostituito',
  DISMISSIONE_LOCALE: 'Locale dismesso',
};

function mostraCredenziale(edge) {
  credenzialiEdge.salva(edge.edgeId, { credenziale: edge.credenziale, scadenza: edge.scadenzaCredenziale });
  finestra(`Credenziale dell'edge ${edge.edgeId}`, html`
    <p>Valida fino a <b>${dataOra(edge.scadenzaCredenziale)}</b>. Va installata sul dispositivo: conservala in modo sicuro.</p>
    <div class="credenziale">${edge.credenziale}</div>
    <p class="aiuto">Questo browser la ricorda, così puoi usarla nel simulatore della pagina di una partita.</p>
    <div class="azioni-modulo"><button type="button" data-copia>Copia</button><button class="primario" type="button" data-annulla>Fatto</button></div>`,
  (corpo) => {
    corpo.querySelector('[data-copia]').addEventListener('click', async () => {
      await navigator.clipboard.writeText(edge.credenziale);
      avviso('Credenziale copiata.');
    });
  });
}

export async function dispositivi(vista) {
  mostra(vista, caricamento());
  const elencoLocali = await get('/locales');
  const nomiLocali = new Map(elencoLocali.map((l) => [l.localeId, l.nome]));

  mostra(vista, html`
    <div class="testata"><div><h1>Dispositivi edge</h1>
      <p class="sottotitolo">Ogni locale ha un edge che coordina i suoi giochi. Qui li registri e ne gestisci le credenziali.</p></div></div>
    <div class="due-colonne">
      <div class="carta"><h2>Registra un dispositivo</h2>
        <form class="modulo" data-modulo="registra">
          <label>Codice dell'edge <input name="edgeId" type="number" min="1" required></label>
          <label>Locale <select name="localeId" required>${opzioni(elencoLocali.filter((l) => l.stato === 'ATTIVO'), (l) => l.localeId, (l) => l.nome, '')}</select></label>
          <div class="azioni-modulo"><button class="primario" type="submit">Registra e genera la credenziale</button></div>
        </form></div>
      <div class="carta"><h2>Consulta un dispositivo</h2>
        <form class="modulo" data-modulo="consulta">
          <label>Codice dell'edge <input name="edgeId" type="number" min="1" required></label>
          <div class="azioni-modulo"><button class="primario" type="submit">Mostra lo stato</button></div>
        </form>
        <div data-stato></div></div>
    </div>
    <div class="carta"><h2>Registrati da questo browser</h2><div data-noti></div></div>`);

  function disegnaNoti() {
    const noti = Object.entries(credenzialiEdge.tutte()).filter(([, d]) => d && d.credenziale);
    mostra(vista.querySelector('[data-noti]'), noti.length ? html`<table>
      <tr><th>Edge</th><th>Locale</th><th>Credenziale valida fino a</th><th></th></tr>
      ${noti.map(([id, d]) => html`<tr><td><b>${id}</b></td><td>${d.localeId ? nomiLocali.get(d.localeId) || d.localeId : '–'}</td>
        <td>${dataOra(d.scadenza)}</td><td><button class="piccolo" type="button" data-azione="stato" data-id="${id}">Stato</button></td></tr>`)}
    </table>` : vuoto('Nessun dispositivo registrato da questo browser. Le API non offrono un elenco degli edge.'));
  }

  async function disegnaStato(edgeId) {
    const e = await get(`/edges/${edgeId}/status`);
    mostra(vista.querySelector('[data-stato]'), html`
      <div class="nota"><p>Edge <b>${e.edgeId}</b>: ${badge(e.stato)} ${e.modalitaOffline ? html`<span class="badge badge-warn">In modalità offline</span>` : ''}</p>
        <div class="riga">
          <button type="button" data-azione="rinnova" data-id="${e.edgeId}">Nuova credenziale</button>
          ${e.stato !== 'REVOCATO' ? html`<button class="pericolo" type="button" data-azione="revoca" data-id="${e.edgeId}">Revoca</button>` : ''}
        </div></div>`);
  }

  alInvio(vista.querySelector('[data-modulo="registra"]'), async (dati, modulo) => {
    const e = await post('/edges', { edgeId: dati.edgeId, localeId: Number(dati.localeId) });
    credenzialiEdge.salva(e.edgeId, { localeId: Number(dati.localeId) });
    modulo.reset();
    mostraCredenziale(e);
    disegnaNoti();
  });
  alInvio(vista.querySelector('[data-modulo="consulta"]'), async (dati) => disegnaStato(dati.edgeId));
  alClic(vista, {
    stato: ({ id }) => disegnaStato(id),
    rinnova: async ({ id }) => {
      const e = await post(`/edges/${id}/credentials`);
      mostraCredenziale(e);
      disegnaNoti();
      await disegnaStato(id);
    },
    revoca: ({ id }) => finestra(`Revoca le credenziali dell'edge ${id}`, html`
      <form class="modulo">
        <label>Motivo <select name="motivo">${Object.entries(MOTIVI).map(([valore, testo]) => html`<option value="${valore}">${testo}</option>`)}</select></label>
        <p class="aiuto">Il dispositivo non potrà più sincronizzarsi né ricevere la configurazione. Si può riattivare con una nuova credenziale.</p>
        <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
          <button class="primario" type="submit">Revoca</button></div>
      </form>`, (corpo, chiudi) => {
      alInvio(corpo.querySelector('form'), async (dati) => {
        await del(`/edges/${id}/credentials?motivo=${encodeURIComponent(dati.motivo)}`);
        credenzialiEdge.salva(id, { credenziale: null });
        chiudi();
        avviso('Credenziali revocate.');
        disegnaNoti();
        await disegnaStato(id);
      });
    }),
  });
  disegnaNoti();
}
