// Giochi installati nei locali, con filtri e avvio di una partita (UC-16, UC-19).
import { get } from '../api.js';
import { alClic, badge, caricamento, html, mostra, opzioni, se, vuoto } from '../ui.js';
import { nuovaPartita } from './partite.js';

export async function giochi(vista, s) {
  mostra(vista, caricamento());
  const [elencoGiochi, elencoLocali, elencoTipologie] = await Promise.all([get('/games'), get('/locales'), get('/game-types')]);
  const localiPerId = new Map(elencoLocali.map((l) => [l.localeId, l]));
  const tipologiePerId = new Map(elencoTipologie.map((t) => [t.gameTypeId, t]));
  const filtro = { locale: '', tipologia: '', soloDisponibili: false };
  const giocatore = !s.role;

  function scheda(g) {
    const l = localiPerId.get(g.localeId);
    const t = tipologiePerId.get(g.gameTypeId);
    return html`
      <article class="scheda-gioco">
        <div class="riga-spazio"><h3>${g.label}</h3>${badge(g.stato)}</div>
        <p class="tenue">${g.nome}${t ? ` · ${t.numeroContendenti} contendenti` : ''}</p>
        <p>${l ? l.nome : `Locale ${g.localeId}`}${l && l.area ? ` · ${l.area}` : ''}</p>
        ${giocatore ? html`<button class="primario" type="button" data-azione="gioca" data-id="${g.gameId}"
            ${se(g.stato !== 'DISPONIBILE', 'disabled')}>Avvia partita</button>` : ''}
      </article>`;
  }

  function disegna() {
    const elenco = elencoGiochi.filter((g) => (!filtro.locale || String(g.localeId) === filtro.locale)
      && (!filtro.tipologia || String(g.gameTypeId) === filtro.tipologia)
      && (!filtro.soloDisponibili || g.stato === 'DISPONIBILE'));
    mostra(vista, html`
      <div class="testata"><div><h1>Giochi</h1>
        <p class="sottotitolo">I giochi installati nei locali e la loro disponibilità in questo momento.</p></div></div>
      <div class="barra-filtri">
        <label>Locale <select data-filtro="locale"><option value="">Tutti i locali</option>
          ${opzioni(elencoLocali, (l) => l.localeId, (l) => l.nome, filtro.locale)}</select></label>
        <label>Tipologia <select data-filtro="tipologia"><option value="">Tutte le tipologie</option>
          ${opzioni(elencoTipologie, (t) => t.gameTypeId, (t) => t.nome, filtro.tipologia)}</select></label>
        <label class="spunta"><input type="checkbox" data-filtro="soloDisponibili" ${se(filtro.soloDisponibili, 'checked')}> Solo disponibili</label>
      </div>
      ${elenco.length ? html`<div class="griglia">${elenco.map(scheda)}</div>` : vuoto('Nessun gioco con questi criteri.')}`);
  }

  vista.addEventListener('change', (evento) => {
    const nome = evento.target.dataset.filtro;
    if (!nome) return;
    filtro[nome] = evento.target.type === 'checkbox' ? evento.target.checked : evento.target.value;
    disegna();
  });
  alClic(vista, {
    gioca: ({ id }) => {
      const gioco = elencoGiochi.find((g) => String(g.gameId) === id);
      nuovaPartita(s, gioco, tipologiePerId.get(gioco.gameTypeId));
    },
  });
  disegna();
}
