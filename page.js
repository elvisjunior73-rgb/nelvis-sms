const byId = id => document.getElementById(id);
try { byId('token').value = sessionStorage.getItem('nelvis-sms') || ''; } catch (e) {}
byId('token').onchange = () => { try { sessionStorage.setItem('nelvis-sms', byId('token').value.trim()); } catch (e) {} };
let pending;
const labels = {queued:'En attente', claimed:'Pris en charge', sent:'Envoyé', failed:'Échec', delivered:'Livré'};
async function call(path, data) {
  const response = await fetch(path, {
    method: data ? 'POST' : 'GET',
    headers: {Authorization:'Bearer '+byId('token').value.trim(), 'Content-Type':'application/json'},
    body: data ? JSON.stringify(data) : undefined
  });
  const result = await response.json();
  if (!response.ok) throw new Error(result.error);
  return result;
}
const say = t => byId('notice').textContent = t;
const date = s => new Date(s * 1000).toLocaleString('fr-FR');
function btn(text, cls, fn) { const b = document.createElement('button'); b.textContent = text; if (cls) b.className = cls; b.onclick = fn; return b; }
async function refreshPair() {
  const r = await call('api/pairings');
  if (!r.pairings.length) { const li = document.createElement('li'); li.className = 'vide'; li.textContent = 'Aucune demande en cours.'; byId('pairings').replaceChildren(li); return; }
  byId('pairings').replaceChildren(...r.pairings.map(p => {
    const li = document.createElement('li'); li.className = 'ligne';
    const c = document.createElement('span'); c.className = 'code'; c.textContent = p.code;
    const t = document.createElement('span'); t.textContent = (p.label || 'puce inconnue') + ' · ' + date(p.created_at);
    li.append(c, t,
      btn('Valider', '', async () => { if (!confirm('Valider le téléphone ' + (p.label || '') + ' (code ' + p.code + ') ?')) return; try { await call('api/pairings/confirm', {code:p.code}); say('Téléphone validé.'); refreshPair(); refreshDev(); } catch (e) { say(e.message); } }),
      btn('Refuser', 'non', async () => { try { await call('api/pairings/refuse', {code:p.code}); say('Demande refusée.'); refreshPair(); } catch (e) { say(e.message); } }));
    return li;
  }));
}
async function refreshDev() {
  const r = await call('api/devices');
  byId('devices').replaceChildren(...r.devices.map(d => {
    const li = document.createElement('li'); li.className = 'ligne';
    const t = document.createElement('span');
    t.textContent = d.label + ' · réf. ' + d.ref + ' · ' + (d.active ? 'actif' : 'désactivé') + ' · vu ' + (d.last_seen ? date(d.last_seen) : 'jamais');
    li.append(t);
    if (d.active) li.append(btn('Désactiver', 'non', async () => { if (!confirm('Désactiver ce téléphone ?')) return; try { await call('api/devices/disable', {ref:d.ref}); refreshDev(); } catch (e) { say(e.message); } }));
    return li;
  }));
}
async function refresh() {
  const result = await call('api/messages');
  byId('history').replaceChildren(...result.messages.map(sms => {
    const item = document.createElement('li');
    let status = labels[sms.state];
    if (sms.state === 'claimed' && Date.now()/1000 - sms.updated_at > 120) status = 'Résultat inconnu';
    item.textContent = date(sms.created_at) + ' · ' + sms.number + ' · ' + status + (sms.detail ? ' (' + sms.detail + ')' : '');
    return item;
  }));
}
const safe = f => () => f().catch(e => say(e.message));
byId('refresh').onclick = safe(refresh);
byId('refreshPair').onclick = safe(refreshPair);
byId('refreshDev').onclick = safe(refreshDev);
byId('send').onsubmit = async event => {
  event.preventDefault();
  const button = event.currentTarget.querySelector('button');
  button.disabled = true;
  try {
    const number = byId('number').value.trim();
    const message = byId('message').value;
    if (!pending || pending.number !== number || pending.message !== message)
      pending = {key:Array.from(crypto.getRandomValues(new Uint8Array(16)), n => n.toString(16).padStart(2, "0")).join(""), number, message};
    await call('api/messages', pending);
    pending = undefined;
    byId('message').value = '';
    say('SMS enregistré.');
    await refresh();
  } catch (error) {
    say(error.message);
  } finally {
    button.disabled = false;
  }
};
if (byId('token').value) { safe(refreshPair)(); safe(refreshDev)(); }
