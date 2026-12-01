// Profilo dell'utente e squadre (UC-04, UC-17).
import { RUOLI, del, get, memoria, post, put, riempiNomi } from '../api.js';
import { alClic, alInvio, avviso, caricamento, finestra, html, mostra, se, vuoto } from '../ui.js';

/** Codici separati da virgole o spazi → elenco di numeri. */
const codici = (testo) => (testo || '').split(/[\s,;]+/).filter(Boolean).map(Number).filter((n) => Number.isInteger(n) && n > 0);

export async function profilo(vista, s) {
  mostra(vista, caricamento());
  const io = await get(`/users/${s.id}`);
  const giocatore = !s.role;
  const chiaveSquadre = `cg.squadre.${s.id}`;

  mostra(vista, html`
    <div class="testata"><div><h1>${giocatore ? 'Profilo e squadre' : 'Profilo'}</h1>
      <p class="sottotitolo">${io.email}${s.role ? ` · ${RUOLI[s.role]}` : ''}</p></div></div>
    <div class="due-colonne">
      <div class="carta"><h2>I tuoi dati</h2>
        <form class="modulo" data-modulo="profilo">
          <label>Nickname <input value="${io.username}" disabled></label>
          <label>Nome <input name="nome" maxlength="100" value="${io.nome || ''}"></label>
          <label>Presentazione <textarea name="bio" maxlength="1000">${io.bio || ''}</textarea></label>
          <label>Foto del profilo <input name="fotoProfilo" type="url" maxlength="500" placeholder="https://…" value="${io.fotoProfilo || ''}"></label>
          ${giocatore ? html`<label class="spunta"><input type="checkbox" name="statisticheVisibili" ${se(io.statisticheVisibili !== false, 'checked')}>
            Mostra le mie statistiche agli altri giocatori</label>
            <span class="aiuto">Se disattivi, gli altri non vedono le tue statistiche e in leaderboard compari in forma anonima.</span>` : ''}
          <div class="azioni-modulo"><button class="primario" type="submit">Salva</button></div>
        </form></div>
      ${giocatore ? html`<div class="carta"><h2>Il tuo codice giocatore</h2>
        <div class="codice-grande">${s.id}</div>
        <p class="tenue">Comunicalo agli altri per giocare contro di te o per entrare nelle loro squadre.</p></div>` : ''}
    </div>
    ${giocatore ? html`<div class="carta"><div class="carta-testa"><h2>Squadre</h2>
        <div class="riga"><button type="button" data-azione="apriSquadra">Apri per codice</button>
          <button class="primario" type="button" data-azione="nuovaSquadra">Nuova squadra</button></div></div>
      <p class="aiuto">Chi crea la squadra ne è il capitano. Una squadra serve per partite e tornei quando ha almeno due membri.</p>
      <div data-squadre>${caricamento()}</div></div>` : ''}`);

  alInvio(vista.querySelector('[data-modulo="profilo"]'), async (dati) => {
    const corpo = { nome: dati.nome || null, bio: dati.bio || null, fotoProfilo: dati.fotoProfilo || null };
    if (giocatore) corpo.statisticheVisibili = dati.statisticheVisibili;
    await put(`/users/${s.id}`, corpo);
    avviso('Profilo aggiornato.');
  });
  if (!giocatore) return undefined;

  const elencoSquadre = vista.querySelector('[data-squadre]');
  const ricordate = () => memoria.leggi(chiaveSquadre, []);
  const ricorda = (id) => memoria.scrivi(chiaveSquadre, [...new Set([...ricordate(), id])]);
  const dimentica = (id) => memoria.scrivi(chiaveSquadre, ricordate().filter((x) => x !== id));

  async function disegnaSquadre() {
    const squadre = [];
    for (const id of ricordate()) {
      try { squadre.push(await get(`/teams/${id}`)); } catch (e) { if (e.status === 404) dimentica(id); }
    }
    mostra(elencoSquadre, squadre.length ? html`<table>
      <tr><th>Codice</th><th>Nome</th><th>Membri</th><th></th></tr>
      ${squadre.map((t) => html`<tr><td>${t.teamId}</td><td><b>${t.nome}</b></td>
        <td>${t.playerIds.map((p, i) => html`${i ? ', ' : ''}<span data-utente="${p}">${p}</span>${i === 0 ? ' (capitano)' : ''}`)}</td>
        <td>${t.playerIds[0] === s.id ? html`<div class="riga">
          <button class="piccolo" type="button" data-azione="modifica" data-id="${t.teamId}">Modifica</button>
          <button class="piccolo pericolo" type="button" data-azione="elimina" data-id="${t.teamId}">Elimina</button></div>`
          : html`<button class="piccolo" type="button" data-azione="nascondi" data-id="${t.teamId}">Togli dall'elenco</button>`}</td></tr>`)}
    </table>` : vuoto('Nessuna squadra: creane una o aprine una con il suo codice.'));
    riempiNomi(elencoSquadre);
  }

  function moduloSquadra(titolo, squadra, salva) {
    finestra(titolo, html`
      <form class="modulo">
        <label>Nome della squadra <input name="nome" required maxlength="50" value="${squadra ? squadra.nome : ''}"></label>
        <label>Altri membri <input name="membri" placeholder="Codici giocatore, separati da virgole"
            value="${squadra ? squadra.playerIds.slice(1).join(', ') : ''}">
          <span class="aiuto">Tu sei il capitano e sei già incluso.</span></label>
        <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
          <button class="primario" type="submit">Salva</button></div>
      </form>`, (corpo, chiudi) => {
      alInvio(corpo.querySelector('form'), async (dati) => {
        await salva({ nome: dati.nome, playerIds: [s.id, ...codici(dati.membri).filter((p) => p !== s.id)] });
        chiudi();
        await disegnaSquadre();
      });
    });
  }

  alClic(vista, {
    nuovaSquadra: () => moduloSquadra('Nuova squadra', null, async (corpo) => {
      const t = await post('/teams', corpo);
      ricorda(t.teamId);
      avviso(`Squadra creata: codice ${t.teamId}.`);
    }),
    apriSquadra: () => finestra('Apri una squadra', html`
      <form class="modulo"><label>Codice della squadra <input name="id" type="number" min="1" required></label>
        <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
          <button class="primario" type="submit">Apri</button></div></form>`, (corpo, chiudi) => {
      alInvio(corpo.querySelector('form'), async (dati) => {
        await get(`/teams/${dati.id}`);
        ricorda(dati.id);
        chiudi();
        await disegnaSquadre();
      });
    }),
    modifica: async ({ id }) => {
      const t = await get(`/teams/${id}`);
      moduloSquadra('Modifica la squadra', t, async (corpo) => {
        await put(`/teams/${id}`, corpo);
        avviso('Squadra aggiornata.');
      });
    },
    elimina: async ({ id }) => {
      if (!confirm('Eliminare la squadra? Le partite già giocate restano nello storico.')) return;
      await del(`/teams/${id}`);
      dimentica(Number(id));
      await disegnaSquadre();
    },
    nascondi: async ({ id }) => { dimentica(Number(id)); await disegnaSquadre(); },
  });
  await disegnaSquadre();
  return undefined;
}
