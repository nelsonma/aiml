/* Painel TUT Modo Rota. Dois conjuntos de fontes com as mesmas colunas: "<nome>_reais" (consultas ao Supabase) e
   "<nome>_demo" (ficheiros simulados). Os cálculos existem nas duas versões; os desenhos escolhem a que está em uso. */

const N = (v) => +v || 0;
const HORAS = {'': [0, 30], manha: [7, 10], meio: [10, 16], tarde: [16, 20], noite: [20, 30]};
const fmt = (n) => Math.round(n).toLocaleString('pt-PT');
const fmt1 = (n) => n.toLocaleString('pt-PT', {minimumFractionDigits: 1, maximumFractionDigits: 1});
const tempo = (s) => {
  s = Math.round(s); const a = Math.abs(s), m = Math.floor(a / 60), r = a % 60;
  return (s < 0 ? '−' : '') + (m ? m + ' min' + (r ? ' ' + r + ' s' : '') : r + ' s');
};
const perda = (s) => (s > 0 ? '+' : '') + tempo(s);

/* Filtros em uso. Chamado dentro dos cálculos, para que se refaçam quando um filtro muda. */
function filtro() {
  const p = dash.params();
  const [h0, h1] = HORAS[p.horas || ''] || HORAS[''];
  return {linha: p.linha || '', dia: p.dia || '', h0, h1, limite: N(p.limite) || 60, dias: N(p.dias) || 90};
}
const passa = (f) => (r) => (!f.linha || r.line_id === f.linha) && (!f.dia || r.day_type === f.dia) && N(r.hour) >= f.h0 && N(r.hour) < f.h1;
const nomes = (rede) => new Map(((rede && rede.stops) || []).map((s) => [s.id, s.name]));
const numLinha = (rede) => new Map(((rede && rede.lines) || []).map((l) => [l.id, l.num]));

/* ---------------------------------------------------------------- leitura das respostas do Supabase */
const textos = (v) => typeof v === 'string' ? [v] : Array.isArray(v) ? v.flatMap(textos) : v && typeof v === 'object' ? Object.values(v).flatMap(textos) : [];
const lerSupabase = ({answer}) => {
  // o conector devolve texto (às vezes dentro de {result} ou de blocos {text}) com as linhas em JSON entre duas etiquetas
  const todos = textos(answer);
  for (const texto of todos) {
    const m = texto.match(/<untrusted-data-[0-9a-f-]+>\s*(\[[\s\S]*\])\s*<\/untrusted-data-[0-9a-f-]+>/);
    if (!m) continue;
    const linhas = JSON.parse(m[1]);
    if (!Array.isArray(linhas)) throw new Error('Resposta inesperada do Supabase');
    return linhas;
  }
  if (Array.isArray(answer) && answer.every((r) => r && typeof r === 'object' && !('text' in r))) return answer;
  throw new Error((todos[0] || 'Resposta vazia do Supabase').slice(0, 200));
};
for (const id of ['resumo', 'diario', 'trocos', 'atrasos', 'paragens', 'lotacao', 'od']) {
  dash.loader(id + '_reais', {description: 'Tira as linhas (JSON) do texto que o conector Supabase devolve.', fn: lerSupabase});
}

/* ---------------------------------------------------------------- cálculos (uma versão por conjunto de dados) */
function trocosAgregados(trocos, f) {
  const m = new Map();
  for (const r of trocos.filter(passa(f))) {
    const k = r.line_id + '|' + r.from_stop + '|' + r.to_stop;
    let e = m.get(k);
    if (!e) m.set(k, e = {line_id: r.line_id, from_stop: r.from_stop, to_stop: r.to_stop, buses: 0, s: 0, re: 0, p: 0});
    const n = N(r.buses); e.buses += n; e.s += n * N(r.sched_sec); e.re += n * N(r.median_sec); e.p += n * N(r.p85_sec);
  }
  return [...m.values()].filter((e) => e.buses > 0).map((e) => ({
    key: e.line_id + '|' + e.from_stop + '|' + e.to_stop, line_id: e.line_id, from_stop: e.from_stop, to_stop: e.to_stop, buses: e.buses,
    sched_sec: Math.round(e.s / e.buses), real_sec: Math.round(e.re / e.buses), p85_sec: Math.round(e.p / e.buses),
    perda_sec: Math.round(e.re / e.buses) - Math.round(e.s / e.buses),
  })).sort((a, b) => b.perda_sec - a.perda_sec || a.key.localeCompare(b.key));
}

function declarar(m) {
  const s = (id) => id + '_' + m;

  dash.calc(s('trocos_top'), {
    inputs: [s('trocos'), 'rede'],
    title: 'Troços: tempo real face ao horário',
    description: 'Por troço entre paragens seguidas, com os filtros em uso: mediana por hora, combinada com peso pelo n.º de autocarros.',
    fn: (trocos, rede) => {
      const nome = nomes(rede), num = numLinha(rede);
      return trocosAgregados(trocos, filtro()).map((t) => ({...t, linha: num.get(t.line_id) || t.line_id,
        origem: nome.get(t.from_stop) || t.from_stop, destino: nome.get(t.to_stop) || t.to_stop}));
    },
  });

  dash.calc(s('kpis'), {
    inputs: [s('diario'), s('atrasos'), s('trocos'), s('lotacao'), s('resumo')],
    title: 'Indicadores',
    description: 'Totais com os filtros em uso. «A horas»: entre 1 min antes e 3 min depois do horário.',
    fn: (diario, atrasos, trocos, lotacao, resumo) => {
      const f = filtro();
      const ultimo = diario.reduce((a, r) => (r.service_day > a ? r.service_day : a), '');
      const corte = ultimo ? new Date(Date.parse(ultimo) - (f.dias - 1) * 864e5).toISOString().slice(0, 10) : '';
      const dias = diario.filter((r) => r.service_day >= corte && (!f.linha || r.line_id === f.linha) && (!f.dia || r.day_type === f.dia));
      const at = atrasos.filter(passa(f));
      const passagens = at.reduce((a, r) => a + N(r.buses), 0);
      const tr = trocosAgregados(trocos, f);
      const lo = lotacao.filter(passa(f));
      const respostas = lo.reduce((a, r) => a + N(r.answers), 0);
      return [{
        viagens: dias.reduce((a, r) => a + N(r.rides), 0),
        dias_medidos: new Set(dias.map((r) => r.service_day)).size,
        passagens,
        a_horas_pct: passagens ? Math.round(1000 * at.reduce((a, r) => a + N(r.on_time), 0) / passagens) / 10 : null,
        atraso_medio_min: passagens ? Math.round(at.reduce((a, r) => a + N(r.delay_sum_sec), 0) / passagens / 6) / 10 : null,
        trocos_medidos: tr.length,
        trocos_lentos: tr.filter((t) => t.perda_sec >= f.limite).length,
        respostas,
        cheios_pct: respostas ? Math.round(1000 * lo.filter((r) => N(r.level) >= 3).reduce((a, r) => a + N(r.answers), 0) / respostas) / 10 : null,
        participantes: resumo.length ? N(resumo[0].participants) : null,
        turmas: resumo.length ? N(resumo[0].groups) : null,
      }];
    },
  });

  dash.calc(s('horas'), {
    inputs: [s('atrasos')],
    title: 'Atraso por linha e hora',
    description: 'Atraso médio das passagens nas paragens, por linha e hora do horário, com os filtros em uso.',
    fn: (atrasos) => {
      const m2 = new Map();
      for (const r of atrasos.filter(passa(filtro()))) {
        const k = r.line_id + '|' + N(r.hour);
        let e = m2.get(k); if (!e) m2.set(k, e = {key: k, line_id: r.line_id, hour: N(r.hour), buses: 0, soma: 0, ok: 0});
        e.buses += N(r.buses); e.soma += N(r.delay_sum_sec); e.ok += N(r.on_time);
      }
      return [...m2.values()].map((e) => ({key: e.key, line_id: e.line_id, hour: e.hour, buses: e.buses,
        atraso_min: Math.round(e.soma / e.buses / 6) / 10, a_horas_pct: Math.round(100 * e.ok / e.buses)}))
        .sort((a, b) => a.line_id.localeCompare(b.line_id) || a.hour - b.hour);
    },
  });

  dash.calc(s('paragens_tab'), {
    inputs: [s('paragens'), s('atrasos'), 'rede'],
    title: 'Paragens: uso, paragens efetivas e atraso',
    description: 'Por paragem, com os filtros em uso. Inclui as paragens da rede sem nenhuma medição.',
    fn: (paragens, atrasos, rede) => {
      const f = filtro(), num = numLinha(rede), m2 = new Map();
      for (const l of (rede && rede.lines) || []) {
        if (f.linha && l.id !== f.linha) continue;
        for (const p of l.patterns) for (const id of p.stops) {
          let e = m2.get(id); if (!e) m2.set(id, e = {stop_id: id, linhas: new Set(), entradas: 0, saidas: 0, nao_passou: 0, passagens: 0, parou: 0, n: 0, soma: 0});
          e.linhas.add(l.num);
        }
      }
      const de = (r) => {
        let e = m2.get(r.stop_id);
        if (!e) m2.set(r.stop_id, e = {stop_id: r.stop_id, linhas: new Set(), entradas: 0, saidas: 0, nao_passou: 0, passagens: 0, parou: 0, n: 0, soma: 0});
        e.linhas.add(num.get(r.line_id) || r.line_id); return e;
      };
      for (const r of paragens.filter(passa(f))) {
        const e = de(r); e.entradas += N(r.boardings); e.saidas += N(r.alightings); e.nao_passou += N(r.no_shows);
        e.passagens += N(r.passes); e.parou += N(r.stopped);
      }
      for (const r of atrasos.filter(passa(f))) { const e = de(r); e.n += N(r.buses); e.soma += N(r.delay_sum_sec); }
      const nome = nomes(rede);
      return [...m2.values()].map((e) => ({stop_id: e.stop_id, paragem: nome.get(e.stop_id) || e.stop_id, linhas: [...e.linhas].sort().join(', '),
        entradas: e.entradas, saidas: e.saidas, total: e.entradas + e.saidas, nao_passou: e.nao_passou, passagens: e.passagens,
        parou_pct: e.passagens ? Math.round(100 * e.parou / e.passagens) : null,
        atraso_min: e.n ? Math.round(e.soma / e.n / 6) / 10 : null}));
    },
  });

  dash.calc(s('lotacao_h'), {
    inputs: [s('lotacao')],
    title: 'Lotação por hora',
    description: 'Respostas a «Como vai o autocarro?» por hora, com os filtros em uso.',
    fn: (lotacao) => {
      const m2 = new Map();
      for (const r of lotacao.filter(passa(filtro()))) {
        const h = N(r.hour); let e = m2.get(h); if (!e) m2.set(h, e = {hour: h, n1: 0, n2: 0, n3: 0, n4: 0, total: 0});
        e['n' + N(r.level)] += N(r.answers); e.total += N(r.answers);
      }
      return [...m2.values()].sort((a, b) => a.hour - b.hour);
    },
  });

  dash.calc(s('od_top'), {
    inputs: [s('od'), 'rede'],
    title: 'Origem e destino',
    description: 'Pares de paragens de entrada e saída, somados com os filtros em uso.',
    fn: (od, rede) => {
      const nome = nomes(rede), num = numLinha(rede), m2 = new Map();
      for (const r of od.filter(passa(filtro()))) {
        const k = r.line_id + '|' + r.from_stop + '|' + r.to_stop;
        let e = m2.get(k); if (!e) m2.set(k, e = {key: k, line_id: r.line_id, linha: num.get(r.line_id) || r.line_id,
          origem: nome.get(r.from_stop) || r.from_stop, destino: nome.get(r.to_stop) || r.to_stop, viagens: 0});
        e.viagens += N(r.trips);
      }
      return [...m2.values()].sort((a, b) => b.viagens - a.viagens || a.key.localeCompare(b.key)).slice(0, 50);
    },
  });

  dash.calc(s('atividade'), {
    inputs: [s('diario')],
    title: 'Viagens por dia',
    description: 'Viagens medidas em cada dia do período, com os filtros de linha e de tipo de dia.',
    fn: (diario) => {
      const f = filtro(), m2 = new Map();
      const ultimo = diario.reduce((a, r) => (r.service_day > a ? r.service_day : a), '');
      const corte = ultimo ? new Date(Date.parse(ultimo) - (f.dias - 1) * 864e5).toISOString().slice(0, 10) : '';
      for (const r of diario) {
        if (r.service_day < corte || (f.linha && r.line_id !== f.linha) || (f.dia && r.day_type !== f.dia)) continue;
        let e = m2.get(r.service_day); if (!e) m2.set(r.service_day, e = {dia: r.service_day, viagens: 0, nao_passou: 0});
        e.viagens += N(r.rides); e.nao_passou += N(r.no_shows);
      }
      return [...m2.values()].sort((a, b) => a.dia.localeCompare(b.dia));
    },
  });
}
declarar('reais');
declarar('demo');

/* ---------------------------------------------------------------- que dados mostrar */
function modo() {
  const p = dash.params().dados || 'auto';
  if (p === 'demo') return 'demo';
  const real = dash.data('diario_reais');
  if (p === 'reais') return 'reais';
  if (real.status === 'loading') return 'espera';
  return real.status === 'ok' && real.data.length ? 'reais' : 'demo';
}
function fonte(nome) {
  const m = modo();
  if (m === 'espera') return {status: 'loading', rows: [], id: null};
  const id = nome + '_' + m, d = dash.data(id);
  return {id, status: d.status, rows: d.status === 'ok' ? d.data || [] : []};
}

const root = document.querySelector('.tut');
if (root) root.style.setProperty('--tut-accent', dash.colors[0]);
const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
const MENSAGEM = {connect: 'Ligue o Supabase para ver os dados reais.', declined: 'O acesso ao Supabase foi recusado neste painel.',
  error: 'Não foi possível carregar estes dados.', missing: 'Fonte de dados em falta.'};

/* Desenho de um gráfico: trata a espera, os erros e o caso sem dados; o resto fica com [pintar]. */
function grafico(nome, calc, pintar, vazio) {
  dash.draw(nome, (alvo) => {
    const f = fonte(calc);
    alvo.classList.toggle('dash-skeleton', f.status === 'loading');
    if (f.status === 'loading') { alvo.replaceChildren(); return; }
    if (f.status !== 'ok') { alvo.replaceChildren(el('p', 'tut-msg', MENSAGEM[f.status] || MENSAGEM.error)); return; }
    if (!f.rows.length) { alvo.replaceChildren(el('p', 'tut-msg', vazio || 'Sem medições com estes filtros.')); return; }
    const caixa = el('div', 'tut-plot'); caixa.dataset.source = f.id;
    alvo.replaceChildren(caixa);
    pintar(caixa, f.rows, f.id);
  });
}

function dica(caixa) {
  const t = el('div', 'tut-tip'); t.hidden = true; caixa.append(t);
  const mostrar = (alvo, linhas) => {
    t.replaceChildren(...linhas.map((l, i) => el('div', i ? '' : 'tut-tip-t', l)));
    t.hidden = false;
    const b = caixa.getBoundingClientRect(), r = alvo.getBoundingClientRect();
    const x = Math.max(4, Math.min(r.left - b.left + r.width / 2 - t.offsetWidth / 2, caixa.clientWidth - t.offsetWidth - 4));
    let y = r.top - b.top - t.offsetHeight - 8; if (y < 0) y = r.bottom - b.top + 8;
    t.style.left = x + 'px'; t.style.top = y + 'px';
  };
  return {
    ligar(alvo, linhas) {
      const abrir = () => mostrar(alvo, linhas());
      alvo.addEventListener('pointerenter', abrir); alvo.addEventListener('focus', abrir); alvo.addEventListener('click', abrir);
      alvo.addEventListener('pointerleave', () => { t.hidden = true; }); alvo.addEventListener('blur', () => { t.hidden = true; });
    },
  };
}

/* ---------------------------------------------------------------- indicadores e frase de abertura */
const KPI = {
  viagens: fmt, dias_medidos: fmt, passagens: fmt, trocos_medidos: fmt, trocos_lentos: fmt, respostas: fmt, participantes: fmt, turmas: fmt,
  a_horas_pct: (v) => fmt1(v) + ' %', cheios_pct: (v) => fmt1(v) + ' %',
  atraso_medio_min: (v) => (v > 0 ? '+' : '') + fmt1(v) + ' min',
};
dash.draw('kpi', (alvo) => {
  const f = fonte('kpis'), k = alvo.dataset.k, v = f.status === 'ok' && f.rows[0] ? f.rows[0][k] : null;
  alvo.classList.toggle('dash-skeleton', f.status === 'loading');
  if (v == null) { alvo.replaceChildren('—'); return; }
  const s = el('span', '', KPI[k](v)); s.dataset.source = f.id; s.dataset.field = k; s.dataset.row = '0';
  alvo.replaceChildren(s);
});
dash.draw('lede', (alvo) => {
  const k = alvo.dataset.k, kp = fonte('kpis'), tr = fonte('trocos_top');
  if (kp.status !== 'ok' || !kp.rows[0]) { alvo.replaceChildren('—'); return; }
  const marca = (texto, id, campo, linha) => { const s = el('span', '', texto); s.dataset.source = id; s.dataset.field = campo; s.dataset.row = String(linha); return s; };
  if (k === 'viagens') alvo.replaceChildren(marca(fmt(kp.rows[0].viagens), kp.id, 'viagens', 0));
  else if (k === 'a_horas') alvo.replaceChildren(kp.rows[0].a_horas_pct == null ? '—' : marca(fmt1(kp.rows[0].a_horas_pct) + ' %', kp.id, 'a_horas_pct', 0));
  else if (tr.status !== 'ok' || !tr.rows[0]) alvo.replaceChildren('—');
  else {
    const t = tr.rows[0];
    alvo.replaceChildren(`${t.origem} → ${t.destino} (linha ${t.linha}), `, marca(perda(t.perda_sec), tr.id, 'perda_sec', 0), ' por passagem');
  }
});

/* ---------------------------------------------------------------- barras: troços lentos e origem-destino */
function barras(caixa, linhas, {valor, texto, etiqueta, detalhe, ref, critico, nota}) {
  const tip = dica(caixa), lista = el('div', 'tut-rows');
  const max = Math.max(ref || 0, ...linhas.map(valor), 1);
  for (const r of linhas) {
    const b = el('button', 'tut-row'); b.type = 'button';
    const l = el('span', 'tut-row-l'); l.append(el('span', 'tut-ln', r.linha), etiqueta(r));
    if (critico && critico(r)) l.append(el('span', 'tut-tag', 'lento'));
    const trilho = el('span', 'tut-track'), barra = el('span', 'tut-bar' + (critico && critico(r) ? ' tut-bar-crit' : ''));
    barra.style.width = Math.max(0, 100 * valor(r) / max) + '%'; trilho.append(barra);
    if (ref) { const m = el('span', 'tut-ref'); m.style.left = 100 * ref / max + '%'; trilho.append(m); }
    b.append(l, el('span', 'tut-row-v', texto(r)), trilho);
    tip.ligar(b, () => detalhe(r));
    lista.append(b);
  }
  caixa.prepend(lista);
  if (nota) caixa.append(el('p', 'tut-foot', nota));
}
grafico('trocos', 'trocos_top', (caixa, linhas) => {
  const lim = filtro().limite, lentos = linhas.filter((t) => t.perda_sec >= lim).length;
  barras(caixa, linhas.slice(0, 10), {
    valor: (t) => Math.max(0, t.perda_sec), texto: (t) => perda(t.perda_sec), etiqueta: (t) => `${t.origem} → ${t.destino}`,
    ref: lim, critico: (t) => t.perda_sec >= lim,
    detalhe: (t) => [`${t.origem} → ${t.destino}`, `Linha ${t.linha}`, `Horário: ${tempo(t.sched_sec)}`, `Real (típico): ${tempo(t.real_sec)}`,
      `Dias piores (percentil 85): ${tempo(t.p85_sec)}`, `${fmt(t.buses)} autocarros medidos`],
    nota: `Os 10 troços com mais tempo perdido, de ${fmt(linhas.length)} medidos. ${fmt(lentos)} passam o limite de ${tempo(lim)}.`,
  });
});
grafico('od', 'od_top', (caixa, linhas) => {
  barras(caixa, linhas.slice(0, 10), {
    valor: (r) => r.viagens, texto: (r) => fmt(r.viagens), etiqueta: (r) => `${r.origem} → ${r.destino}`,
    detalhe: (r) => [`${r.origem} → ${r.destino}`, `Linha ${r.linha}`, `${fmt(r.viagens)} viagens medidas`],
    nota: 'Os 10 pares mais frequentes.',
  });
});

/* ---------------------------------------------------------------- mapa de calor: atraso por linha e hora */
grafico('horas', 'horas', (caixa, linhas) => {
  const rede = dash.data('rede').data || {}, info = new Map((rede.lines || []).map((l) => [l.id, l]));
  const ids = [...new Set(linhas.map((r) => r.line_id))].sort();
  const h0 = d3.min(linhas, (r) => r.hour), h1 = d3.max(linhas, (r) => r.hour), horas = d3.range(h0, h1 + 1);
  const por = new Map(linhas.map((r) => [r.key, r]));
  const tip = dica(caixa), rolo = el('div', 'tut-scroll'), g = el('div', 'tut-heat');
  g.style.gridTemplateColumns = `max-content repeat(${horas.length}, minmax(24px, 1fr))`;
  g.style.minWidth = Math.max(280, 110 + horas.length * 26) + 'px';
  g.append(el('span'));
  for (const h of horas) g.append(el('span', 'tut-heat-h', h % 24 + 'h'));
  for (const id of ids) {
    const l = info.get(id);
    g.append(el('span', 'tut-heat-l', l ? `${l.num} · ${l.name.split('–')[0].replace('Linha', '').trim()}` : id));
    for (const h of horas) {
      const r = por.get(id + '|' + h);
      if (!r) { const v = el('span', 'tut-cell tut-cell-none'); v.title = 'Sem medições'; g.append(v); continue; }
      const c = el('button', 'tut-cell', fmt1(r.atraso_min)); c.type = 'button';
      const nivel = Math.max(0, Math.min(1, r.atraso_min / 8));
      c.style.setProperty('--v', String(Math.round(8 + nivel * 92)));
      if (nivel > 0.55) c.classList.add('tut-cell-dark');
      tip.ligar(c, () => [`Linha ${l ? l.num : id}, ${h % 24}h`, `Atraso médio: ${fmt1(r.atraso_min)} min`, `A horas: ${r.a_horas_pct} %`, `${fmt(r.buses)} passagens medidas`]);
      g.append(c);
    }
  }
  rolo.append(g); caixa.prepend(rolo);
});

/* ---------------------------------------------------------------- lotação por hora */
grafico('lotacao', 'lotacao_h', (caixa, linhas) => {
  const NOMES = ['Quase vazio', 'Há lugares', 'Só em pé', 'Cheio'];
  const max = d3.max(linhas, (r) => r.total), tip = dica(caixa), cols = el('div', 'tut-cols'), eixo = el('div', 'tut-colx');
  for (const r of linhas) {
    const c = el('button', 'tut-col'); c.type = 'button';
    c.style.height = Math.max(6, 100 * r.total / max) + '%';
    c.setAttribute('aria-label', `${r.hour % 24}h: ${r.total} respostas`);
    for (let n = 1; n <= 4; n++) if (r['n' + n]) { const s = el('span', 'tut-seg tut-l' + n); s.style.flex = r['n' + n] + ' 1 0'; c.append(s); }
    tip.ligar(c, () => [`${r.hour % 24}h · ${fmt(r.total)} respostas`, ...NOMES.map((t, i) => `${t}: ${Math.round(100 * r['n' + (i + 1)] / r.total)} %`)]);
    cols.append(c); eixo.append(el('span', '', r.hour % 24 + 'h'));
  }
  caixa.prepend(cols, eixo);
  const pior = linhas.filter((r) => r.total >= 5).sort((a, b) => (b.n3 + b.n4) / b.total - (a.n3 + a.n4) / a.total)[0];
  if (pior) caixa.append(el('p', 'tut-foot', `Hora mais cheia: ${pior.hour % 24}h, com ${Math.round(100 * (pior.n3 + pior.n4) / pior.total)} % das respostas «só em pé» ou «cheio».`));
}, 'Ainda não há respostas de lotação com estes filtros.');

/* ---------------------------------------------------------------- viagens por dia */
grafico('atividade', 'atividade', (caixa, linhas) => {
  const W = Math.max(260, caixa.clientWidth), H = 220, m = {t: 12, r: 14, b: 24, l: 34};
  const x = d3.scaleUtc().domain(d3.extent(linhas, (r) => new Date(r.dia))).range([m.l, W - m.r]);
  const y = d3.scaleLinear().domain([0, d3.max(linhas, (r) => r.viagens) || 1]).nice(4).range([H - m.b, m.t]);
  const svg = d3.select(caixa).insert('svg', ':first-child').attr('class', 'tut-svg').attr('viewBox', `0 0 ${W} ${H}`)
    .attr('role', 'img').attr('aria-label', 'Viagens medidas por dia');
  svg.append('g').attr('class', 'tut-gridline').attr('transform', `translate(${m.l},0)`)
    .call(d3.axisLeft(y).ticks(4).tickSize(-(W - m.l - m.r)).tickFormat((v) => fmt(v)));
  svg.append('g').attr('transform', `translate(0,${H - m.b})`)
    .call(d3.axisBottom(x).ticks(Math.max(2, Math.floor(W / 110))).tickSizeOuter(0).tickFormat(d3.utcFormat('%d/%m')));
  const pts = linhas.map((r) => [x(new Date(r.dia)), y(r.viagens)]);
  svg.append('path').attr('d', d3.area().x((p) => p[0]).y0(y(0)).y1((p) => p[1])(pts)).style('fill', dash.colors[0]).style('opacity', 0.14);
  svg.append('path').attr('d', d3.line()(pts)).style('fill', 'none').style('stroke', dash.colors[0]).style('stroke-width', 2).style('stroke-linejoin', 'round');
  const fim = pts[pts.length - 1];
  svg.append('circle').attr('cx', fim[0]).attr('cy', fim[1]).attr('r', 4).style('fill', dash.colors[0]).style('stroke', 'var(--color-panel)').style('stroke-width', 2);
  const foco = svg.append('circle').attr('r', 4).style('fill', 'var(--color-panel)').style('stroke', dash.colors[0]).style('stroke-width', 2).style('display', 'none');
  const t = el('div', 'tut-tip'); t.hidden = true; caixa.append(t);
  svg.append('rect').attr('x', m.l).attr('y', m.t).attr('width', W - m.l - m.r).attr('height', H - m.t - m.b).style('fill', 'transparent')
    .on('pointermove', (ev) => {
      const k = caixa.clientWidth / W, px = d3.pointer(ev)[0];
      const i = d3.leastIndex(pts, (p) => Math.abs(p[0] - px)), r = linhas[i];
      foco.style('display', null).attr('cx', pts[i][0]).attr('cy', pts[i][1]);
      t.replaceChildren(el('div', 'tut-tip-t', d3.utcFormat('%d/%m/%Y')(new Date(r.dia))), el('div', '', `${fmt(r.viagens)} viagens`),
        ...(r.nao_passou ? [el('div', '', `${r.nao_passou} «o autocarro não passou»`)] : []));
      t.hidden = false;
      t.style.left = Math.max(4, Math.min(pts[i][0] * k - t.offsetWidth / 2, caixa.clientWidth - t.offsetWidth - 4)) + 'px';
      t.style.top = Math.max(0, pts[i][1] * k - t.offsetHeight - 10) + 'px';
    })
    .on('pointerleave', () => { foco.style('display', 'none'); t.hidden = true; });
  const total = d3.sum(linhas, (r) => r.viagens);
  caixa.append(el('p', 'tut-foot', `${fmt(total)} viagens em ${fmt(linhas.length)} dias; no último dia, ${fmt(linhas[linhas.length - 1].viagens)}.`));
});

/* ---------------------------------------------------------------- mapa da rede */
dash.draw('mapa', (alvo) => {
  const pg = fonte('paragens_tab'), tr = fonte('trocos_top'), rd = dash.data('rede');
  const espera = pg.status === 'loading' || rd.status === 'loading';
  alvo.classList.toggle('dash-skeleton', espera);
  if (espera) { alvo.replaceChildren(); return; }
  if (pg.status !== 'ok' || rd.status !== 'ok') { alvo.replaceChildren(el('p', 'tut-msg', MENSAGEM[pg.status] || MENSAGEM.error)); return; }
  const rede = rd.data, f = filtro();
  const caixa = el('div', 'tut-plot'); caixa.dataset.source = `${pg.id} ${tr.id} rede`;
  alvo.replaceChildren(caixa);
  const lat0 = d3.mean(rede.stops, (s) => s.lat), k = Math.cos(lat0 * Math.PI / 180);
  const xs = d3.extent(rede.stops, (s) => s.lon * k), ys = d3.extent(rede.stops, (s) => s.lat);
  const W = Math.max(280, caixa.clientWidth), pad = 18;
  const H = Math.round(Math.max(260, Math.min((W - 2 * pad) * (ys[1] - ys[0]) / (xs[1] - xs[0]) + 2 * pad, 640, W * 1.3)));
  const esc = Math.min((W - 2 * pad) / (xs[1] - xs[0]), (H - 2 * pad) / (ys[1] - ys[0]));
  const ox = (W - (xs[1] - xs[0]) * esc) / 2, oy = (H - (ys[1] - ys[0]) * esc) / 2;
  const P = (lat, lon) => [ox + (lon * k - xs[0]) * esc, H - oy - (lat - ys[0]) * esc];
  const svg = d3.select(caixa).append('svg').attr('class', 'tut-svg').attr('viewBox', `0 0 ${W} ${H}`)
    .attr('role', 'img').attr('aria-label', 'Mapa da rede TUT com o uso de cada paragem e os troços lentos');
  for (const l of rede.lines) for (const p of l.patterns) {
    if (p.shape.length < 2) continue;
    const ativa = !f.linha || l.id === f.linha;
    svg.append('path').attr('d', d3.line()(p.shape.map(([a, b]) => P(a, b)))).style('fill', 'none')
      .style('stroke', 'var(--cds-chart-muted, var(--color-fg-muted))').style('stroke-width', ativa ? 2 : 1).style('opacity', ativa ? 0.75 : 0.25)
      .style('stroke-linejoin', 'round');
  }
  const pos = new Map(rede.stops.map((s) => [s.id, P(s.lat, s.lon)]));
  const tip = dica(caixa);
  for (const t of tr.status === 'ok' ? tr.rows.filter((r) => r.perda_sec >= f.limite) : []) {
    const a = pos.get(t.from_stop), b = pos.get(t.to_stop); if (!a || !b) continue;
    const seg = svg.append('line').attr('x1', a[0]).attr('y1', a[1]).attr('x2', b[0]).attr('y2', b[1])
      .style('stroke', 'var(--tut-crit)').style('stroke-width', 5).style('stroke-linecap', 'round').attr('tabindex', 0);
    tip.ligar(seg.node(), () => [`${t.origem} → ${t.destino}`, `Linha ${t.linha}`, `Perde ${tempo(t.perda_sec)} por passagem`, `${fmt(t.buses)} autocarros medidos`]);
  }
  const max = d3.max(pg.rows, (r) => r.total) || 1, raio = d3.scaleSqrt().domain([0, max]).range([2.5, Math.max(9, Math.min(20, W / 45))]);
  for (const r of pg.rows.slice().sort((a, b) => b.total - a.total)) {
    const p = pos.get(r.stop_id); if (!p) continue;
    const c = svg.append('circle').attr('cx', p[0]).attr('cy', p[1]).attr('r', raio(r.total)).attr('tabindex', 0)
      .style('fill', r.total ? dash.colors[0] : 'var(--color-panel)').style('fill-opacity', r.total ? 0.7 : 1)
      .style('stroke', r.total ? 'var(--color-panel)' : 'var(--cds-chart-muted, var(--color-fg-muted))').style('stroke-width', r.total ? 2 : 1);
    tip.ligar(c.node(), () => [r.paragem, `Linhas ${r.linhas}`, `${fmt(r.entradas)} entradas · ${fmt(r.saidas)} saídas`,
      r.parou_pct == null ? 'Sem passagens medidas' : `O autocarro parou em ${r.parou_pct} % das ${fmt(r.passagens)} passagens`,
      ...(r.atraso_min == null ? [] : [`Atraso médio: ${fmt1(r.atraso_min)} min`])]);
  }
  // nomes das paragens mais usadas, só onde cabem sem tapar outro nome (o resto vê-se ao apontar)
  const postos = [];
  for (const r of pg.rows.slice().sort((a, b) => b.total - a.total).slice(0, 12)) {
    const p = pos.get(r.stop_id); if (!p || !r.total || postos.length >= (W < 520 ? 4 : 6)) continue;
    const larg = r.paragem.length * 6.2 + 4, direita = p[0] + raio(r.total) + 4 + larg < W;
    const x0 = direita ? p[0] + raio(r.total) + 4 : p[0] - raio(r.total) - 4 - larg, cx = [x0, p[1] - 9, x0 + larg, p[1] + 7];
    if (x0 < 0 || postos.some((q) => cx[0] < q[2] && cx[2] > q[0] && cx[1] < q[3] && cx[3] > q[1])) continue;
    postos.push(cx);
    svg.append('text').attr('x', direita ? x0 : x0 + larg).attr('y', p[1] + 4).attr('text-anchor', direita ? 'start' : 'end')
      .style('fill', 'var(--color-fg)').style('paint-order', 'stroke').style('stroke', 'var(--color-panel)').style('stroke-width', 3)
      .style('pointer-events', 'none').text(r.paragem);
  }
});

/* ---------------------------------------------------------------- tabela das paragens */
grafico('paragens', 'paragens_tab', (caixa, todas, id) => {
  const p = dash.params(), ordem = p.ordem || 'menos', n = N(p.n) || 10;
  const cmp = {
    menos: (a, b) => a.total - b.total || a.passagens - b.passagens || a.paragem.localeCompare(b.paragem, 'pt'),
    mais: (a, b) => b.total - a.total || a.paragem.localeCompare(b.paragem, 'pt'),
    parou: (a, b) => (a.parou_pct ?? 999) - (b.parou_pct ?? 999) || b.passagens - a.passagens,
    atraso: (a, b) => (b.atraso_min ?? -999) - (a.atraso_min ?? -999),
  }[ordem];
  const linhas = todas.slice().sort(cmp).slice(0, n), max = d3.max(todas, (r) => r.total) || 1;
  const COLS = [['paragem', 'Paragem'], ['linhas', 'Linhas'], ['entradas', 'Entradas'], ['saidas', 'Saídas'], ['total', 'Uso total'],
    ['parou_pct', 'O autocarro parou'], ['atraso_min', 'Atraso médio']];
  const rolo = el('div', 'tut-scroll'), t = el('table', 'tut-table'), cab = el('tr'), corpo = el('tbody');
  t.dataset.source = id; t.dataset.rowKey = 'stop_id';
  for (const [campo, titulo] of COLS) {
    const th = el('th', ['entradas', 'saidas', 'parou_pct', 'atraso_min'].includes(campo) ? 'tut-num' : (campo === 'total' ? 'tut-use' : ''), titulo);
    th.dataset.field = campo; th.scope = 'col'; cab.append(th);
  }
  for (const r of linhas) {
    const tr = el('tr'); tr.dataset.key = r.stop_id;
    const uso = el('td', 'tut-use'), fila = el('div'), barra = el('div', 'tut-mini');
    fila.style.cssText = 'display:flex;align-items:center;gap:8px';
    barra.style.width = 100 * r.total / max + '%'; barra.style.flex = '0 1 auto';
    fila.append(el('span', r.total ? 'tut-num' : 'tut-num tut-zero', fmt(r.total)), barra); uso.append(fila);
    const parou = el('td', 'tut-num');
    if (r.parou_pct == null) parou.append(el('span', 'tut-zero', 'sem medições'));
    else parou.append(el('span', 'tut-pill' + (r.parou_pct < 25 ? ' tut-pill-warn' : ''), `${r.parou_pct} % de ${fmt(r.passagens)}`));
    tr.append(el('td', '', r.paragem), el('td', '', r.linhas), el('td', 'tut-num', fmt(r.entradas)), el('td', 'tut-num', fmt(r.saidas)), uso, parou,
      el('td', 'tut-num' + (r.atraso_min == null ? ' tut-zero' : ''), r.atraso_min == null ? '—' : fmt1(r.atraso_min) + ' min'));
    corpo.append(tr);
  }
  const thead = el('thead'); thead.append(cab); t.append(thead, corpo); rolo.append(t); caixa.append(rolo);
  const semUso = todas.filter((r) => !r.total).length;
  caixa.append(el('p', 'tut-foot', `${fmt(linhas.length)} de ${fmt(todas.length)} paragens. ${fmt(semUso)} não têm nenhuma entrada ou saída medida com estes filtros.`));
});

/* ---------------------------------------------------------------- filtros e avisos */
const controlos = document.querySelectorAll('.tut [data-p]');
controlos.forEach((c) => c.addEventListener('change', () => {
  dash.setParams({[c.dataset.p]: 'num' in c.dataset ? Number(c.value) : c.value});
}));
document.querySelectorAll('#f-repor').forEach((b) => b.addEventListener('click', () => dash.resetParams()));

dash.onData(() => {
  const p = dash.params(), m = modo();
  controlos.forEach((c) => { if (document.activeElement !== c && p[c.dataset.p] != null) c.value = String(p[c.dataset.p]); });
  const vazio = m === 'reais' && dash.data('diario_reais').status === 'ok' && !dash.data('diario_reais').data.length;
  document.querySelectorAll('#aviso-demo, #chip-demo').forEach((e) => { e.hidden = m !== 'demo'; });
  document.querySelectorAll('#chip-reais').forEach((e) => { e.hidden = m !== 'reais'; });
  document.querySelectorAll('#aviso-vazio').forEach((e) => { e.hidden = !vazio; });
});
