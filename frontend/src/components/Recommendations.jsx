import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ArrowUpRight, Building2, KeyRound, LibraryBig, LoaderCircle, PowerOff, RefreshCw, Sparkles, TriangleAlert } from 'lucide-react';
import { api } from '../api';
import { money } from '../catalog';
import { Artwork, Button, Empty, ErrorBox, Loading, SectionHeading } from './UI';

const STATUSES = new Set(['disabled', 'unavailable', 'empty', 'pending', 'ready', 'failed']);
const POLL_START_MS = 3000;
const POLL_MAX_MS = 15000;
const dateTimeFormatter = new Intl.DateTimeFormat('pt-BR', { dateStyle: 'medium', timeStyle: 'short' });

function formatDateTime(value) {
  const parsed = value ? new Date(value) : null;
  return parsed && !Number.isNaN(parsed.getTime()) ? dateTimeFormatter.format(parsed) : null;
}

// Defensive normalisation: the page never trusts the response shape blindly.
export function normalizeRecommendations(raw) {
  if (!raw || typeof raw !== 'object' || !STATUSES.has(raw.status)) {
    throw new Error('O servidor retornou recomendações em um formato inesperado.');
  }
  const seen = new Set();
  const items = (Array.isArray(raw.items) ? raw.items : []).filter(item => {
    const id = item?.game?.id;
    if (!Number.isFinite(id) || seen.has(id) || typeof item.reason !== 'string' || !item.reason.trim() || typeof item.game.title !== 'string') return false;
    seen.add(id);
    return true;
  }).map(item => ({ game: { ...item.game, categoryIds: Array.isArray(item.game.categoryIds) ? item.game.categoryIds : [] }, reason: item.reason.trim() }));
  return {
    status: raw.status,
    generatedAt: typeof raw.generatedAt === 'string' ? raw.generatedAt : null,
    stale: Boolean(raw.stale),
    message: typeof raw.message === 'string' && raw.message.trim() ? raw.message.trim() : null,
    items,
  };
}

export function Recommendations({ data, openGame, goStore, notify }) {
  const [result, setResult] = useState(null);
  const [error, setError] = useState(null);
  const [loading, setLoading] = useState(true);
  const [retrying, setRetrying] = useState(false);
  const pollDelay = useRef(POLL_START_MS);
  const libraryKey = useMemo(() => data.library.map(entry => entry.id).sort((a, b) => a - b).join(','), [data.library]);

  const load = useCallback(async ({ signal, silent = false } = {}) => {
    if (!silent) { setLoading(true); setError(null); }
    try {
      const next = normalizeRecommendations(await api('/me/recommendations', { signal }));
      if (signal?.aborted) return;
      setResult(next); setError(null);
    } catch (e) {
      if (e.name === 'AbortError') return;
      // A failed background poll keeps what is on screen (and re-arms the poll); only a visible load shows the error.
      if (!silent) setError(e);
      else setResult(previous => previous && { ...previous });
    } finally {
      if (!silent && !signal?.aborted) setLoading(false);
    }
  }, []);

  // Reload whenever the library changes (e.g. a game bought from this page): the backend schedules a new generation.
  useEffect(() => {
    const controller = new AbortController();
    pollDelay.current = POLL_START_MS;
    load({ signal: controller.signal });
    return () => controller.abort();
  }, [load, libraryKey]);

  // Poll with backoff while the AI is working; stop as soon as the state is final.
  useEffect(() => {
    if (result?.status !== 'pending') { pollDelay.current = POLL_START_MS; return; }
    const controller = new AbortController();
    const timer = setTimeout(() => {
      pollDelay.current = Math.min(Math.round(pollDelay.current * 1.5), POLL_MAX_MS);
      load({ signal: controller.signal, silent: true });
    }, pollDelay.current);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [result, load]);

  async function retry() {
    setRetrying(true);
    try {
      setResult(normalizeRecommendations(await api('/me/recommendations/retry', { method: 'POST' })));
      pollDelay.current = POLL_START_MS;
      notify('Nova geração solicitada. A IA está analisando sua biblioteca.');
    } catch (e) {
      notify(e.message, true);
      await load({ silent: true });
    } finally {
      setRetrying(false);
    }
  }

  // Prefer the catalogue already loaded in the app (fresh prices) and hide games bought meanwhile.
  const owned = useMemo(() => new Set(data.library.map(entry => entry.gameId)), [data.library]);
  const items = useMemo(() => (result?.items || [])
    .filter(item => !owned.has(item.game.id))
    .map(item => ({ ...item, game: data.games.find(game => game.id === item.game.id) || item.game })), [result, owned, data.games]);
  const generatedAt = formatDateTime(result?.generatedAt);

  return <>
    <SectionHeading eyebrow="CURADORIA COM INTELIGÊNCIA ARTIFICIAL" title="Recomendados para você">
      {result?.status === 'ready' && generatedAt && <span className="count-pill">Gerado em {generatedAt}</span>}
    </SectionHeading>
    {loading ? <Loading text="Buscando suas recomendações…" />
      : error ? <ErrorBox error={error} retry={() => load()} />
      : result && <>
        <StatusPanel result={result} hasItems={items.length > 0} generatedAt={generatedAt} retrying={retrying} onRetry={retry} goStore={goStore} />
        {items.length > 0 && <div className={`rec-list ${result.stale ? 'rec-list-stale' : ''}`}>
          {items.map((item, index) => <RecommendationCard key={item.game.id} rank={index + 1} item={item} data={data} onOpen={() => openGame(item.game)} />)}
        </div>}
        {result.status === 'ready' && items.length === 0 && <Empty icon={Sparkles} title="Nada novo por enquanto." action={<Button onClick={goStore}>Explorar a loja<ArrowUpRight size={17} /></Button>}>As sugestões anteriores já estão na sua biblioteca ou saíram do catálogo. Adicione outro jogo para a IA gerar novas recomendações.</Empty>}
        {items.length > 0 && <p className="rec-disclaimer"><Sparkles size={14} />Sugestões geradas pela OpenAI a partir dos jogos, horas jogadas e notas da sua biblioteca. Seus dados pessoais e comentários não são enviados. A IA pode cometer erros.</p>}
      </>}
  </>;
}

function StatusPanel({ result, hasItems, generatedAt, retrying, onRetry, goStore }) {
  switch (result.status) {
    case 'disabled':
      return <Empty icon={PowerOff} title="Recomendações desativadas.">{result.message || 'As recomendações por IA não estão habilitadas neste servidor.'}</Empty>;
    case 'unavailable':
      return <Empty icon={KeyRound} title="Recomendações indisponíveis.">{result.message || 'A integração com a OpenAI ainda não foi configurada.'}</Empty>;
    case 'empty':
      return <Empty icon={LibraryBig} title="Ainda não há o que recomendar." action={<Button onClick={goStore}>Explorar a loja<ArrowUpRight size={17} /></Button>}>{result.message || 'Adicione jogos à sua biblioteca para receber recomendações.'}</Empty>;
    case 'pending':
      return <div className="rec-status rec-status-pending" role="status">
        <LoaderCircle size={20} className="spin" />
        <div><strong>{result.message || 'A IA está analisando sua biblioteca…'}</strong>
          <p>{hasItems ? `Enquanto isso, você vê as sugestões anteriores${generatedAt ? `, geradas em ${generatedAt}` : ''}. Esta página se atualiza sozinha.` : 'Isso costuma levar alguns segundos. Esta página se atualiza sozinha.'}</p></div>
      </div>;
    case 'failed':
      return <div className="rec-status rec-status-failed" role="alert">
        <TriangleAlert size={20} />
        <div><strong>Não foi possível gerar novas recomendações.</strong>
          <p>{result.message || 'A IA não respondeu como esperado.'}{hasItems && ` Abaixo estão as sugestões anteriores${generatedAt ? `, geradas em ${generatedAt}` : ''}.`}</p>
          <Button variant="secondary" busy={retrying} onClick={onRetry}><RefreshCw size={15} />Tentar novamente</Button></div>
      </div>;
    case 'ready':
      return result.stale ? <div className="rec-status" role="status"><RefreshCw size={18} /><div><strong>Sua biblioteca mudou.</strong><p>Uma nova geração será feita em breve.</p></div></div> : null;
    default:
      return null;
  }
}

function RecommendationCard({ rank, item, data, onOpen }) {
  const { game, reason } = item;
  const categories = game.categoryIds.map(id => data.categories.find(category => category.id === id)?.name).filter(Boolean);
  const developer = data.developers.find(value => value.id === game.developerId)?.name;
  return <article className="rec-card">
    <button className="rec-card-image" onClick={onOpen} aria-label={`Ver detalhes de ${game.title}`}><Artwork title={game.title} /><span className="rec-rank">#{rank}</span></button>
    <div className="rec-card-body">
      <div className="rec-card-top">
        <div><h3>{game.title}</h3>{developer && <span className="rec-developer"><Building2 size={13} />{developer}</span>}</div>
        {Number.isFinite(Number(game.price)) && <strong className="rec-price">{money(Number(game.price))}</strong>}
      </div>
      {categories.length > 0 && <div className="detail-tags">{categories.map(name => <span className="tag" key={name}>{name}</span>)}</div>}
      <blockquote className="rec-reason"><Sparkles size={15} /><p>{reason}</p></blockquote>
      <Button variant="secondary" onClick={onOpen}>Ver jogo<ArrowUpRight size={16} /></Button>
    </div>
  </article>;
}
