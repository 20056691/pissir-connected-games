// Utenti, stato degli account e ruoli (UC-05), per l'amministratore di piattaforma.
import { RUOLI, get, put } from '../api.js';
import { avviso, badge, caricamento, errore, html, mostra, scelto, se, vuoto } from '../ui.js';

const STATI = { IN_ATTESA: 'In attesa', ATTIVO: 'Attivo', SOSPESO: 'Sospeso', DISABILITATO: 'Disabilitato' };

export async function utenti(vista, s) {
  mostra(vista, caricamento());
  let elenco = await get('/users');
  const filtro = { testo: '', stato: '' };

  mostra(vista, html`
    <div class="testata"><div><h1>Utenti</h1>
      <p class="sottotitolo">Attiva gli account, sospendili e assegna i ruoli. Un nuovo ruolo vale subito: l'utente collegato vede il nuovo menu al primo cambio di pagina, al più entro 30 secondi.</p></div></div>
    <div class="barra-filtri">
      <label>Cerca <input data-filtro="testo" placeholder="Nickname o e-mail"></label>
      <label>Stato <select data-filtro="stato"><option value="">Tutti</option>
        ${Object.entries(STATI).map(([valore, testo]) => html`<option value="${valore}">${testo}</option>`)}</select></label>
    </div>
    <div data-elenco></div>`);
  const contenitore = vista.querySelector('[data-elenco]');

  function disegna() {
    const testo = filtro.testo.toLowerCase();
    const scelti = elenco.filter((u) => (!filtro.stato || u.stato === filtro.stato)
      && (!testo || u.username.toLowerCase().includes(testo) || u.email.toLowerCase().includes(testo)));
    const inAttesa = elenco.filter((u) => u.stato === 'IN_ATTESA').length;
    mostra(contenitore, html`
      ${inAttesa ? html`<div class="nota">${inAttesa === 1 ? '1 account attende' : `${inAttesa} account attendono`} di essere attivati.</div>` : ''}
      ${scelti.length ? html`<div class="tabella-contenitore"><table>
        <tr><th>Codice</th><th>Nickname</th><th>E-mail</th><th>Stato</th><th>Cambia stato</th><th>Ruolo</th></tr>
        ${scelti.map((u) => {
          const io = u.id === s.id;
          return html`<tr><td>${u.id}</td><td><b>${u.username}</b>${io ? ' (tu)' : ''}</td><td>${u.email}</td><td>${badge(u.stato)}</td>
            <td><select data-stato="${u.id}" ${se(io, 'disabled')} aria-label="Stato di ${u.username}">
              ${Object.entries(STATI).map(([valore, nome]) => html`<option value="${valore}" ${scelto(valore, u.stato)}>${nome}</option>`)}</select></td>
            <td><select data-ruolo="${u.id}" ${se(io, 'disabled')} aria-label="Ruolo di ${u.username}">
              <option value="">Giocatore</option>
              ${Object.entries(RUOLI).map(([valore, nome]) => html`<option value="${valore}" ${scelto(valore, u.role || '')}>${nome}</option>`)}</select></td></tr>`;
        })}</table></div>` : vuoto('Nessun utente con questi criteri.')}`);
  }

  function aggiornaUtente(aggiornato) {
    elenco = elenco.map((u) => (u.id === aggiornato.id ? aggiornato : u));
    disegna();
  }

  vista.addEventListener('input', (evento) => {
    if (evento.target.dataset.filtro === 'testo') { filtro.testo = evento.target.value; disegna(); }
  });
  vista.addEventListener('change', async (evento) => {
    const el = evento.target;
    if (el.dataset.filtro === 'stato') { filtro.stato = el.value; disegna(); return; }
    try {
      if (el.dataset.stato) {
        aggiornaUtente(await put(`/users/${el.dataset.stato}/status`, { stato: el.value }));
        avviso(`Stato aggiornato: ${STATI[el.value]}.`);
      } else if (el.dataset.ruolo) {
        aggiornaUtente(await put(`/users/${el.dataset.ruolo}/role`, { role: el.value || null }));
        avviso(el.value ? `Ruolo assegnato: ${RUOLI[el.value]}.` : "L'utente ora è un giocatore.");
      }
    } catch (e) {
      errore(e);
      disegna();
    }
  });
  disegna();
}
