// Filtros por coluna no estilo do Excel, aplicados no navegador (a lista inteira já vem do servidor).
// "list": a pessoa marca os valores que quer ver. "text": a linha passa se algum valor da coluna contém o termo.
// Uma coluna pode ter vários valores por linha (ex.: fiscais): a linha passa se QUALQUER um deles passar.

export type ColumnFilterKind = "list" | "text";

export type ColumnFilterDef<T> = {
  id: string;
  kind: ColumnFilterKind;
  /** Valores da linha nesta coluna, já no texto que aparece na lista do filtro. */
  values: (item: T) => string[];
  /** Ordem da lista do filtro. Sem isso, ordem alfabética. */
  sortKey?: (item: T) => string | number;
};

export type ColumnFilterValue = { kind: "list"; selected: string[] } | { kind: "text"; term: string };
export type ColumnFilterState = Record<string, ColumnFilterValue>;

/** Minúsculas e sem acento, para "Joao" achar "JOÃO". */
export function normalizar(texto: string) {
  return texto.normalize("NFD").replace(/[̀-ͯ]/g, "").toLocaleLowerCase("pt-BR").trim();
}

function passa<T>(item: T, def: ColumnFilterDef<T>, filtro: ColumnFilterValue | undefined) {
  if (!filtro) return true;
  const valores = def.values(item);
  if (filtro.kind === "list") {
    const marcados = new Set(filtro.selected);
    return valores.some(valor => marcados.has(valor));
  }
  const termo = normalizar(filtro.term);
  return !termo || valores.some(valor => normalizar(valor).includes(termo));
}

/** Aplica todos os filtros ativos, menos o da coluna `ignorar` (usado para montar a lista em cascata). */
export function aplicarFiltros<T>(itens: T[], defs: ColumnFilterDef<T>[], estado: ColumnFilterState, ignorar?: string) {
  const ativos = defs.filter(def => def.id !== ignorar && estado[def.id]);
  if (!ativos.length) return itens;
  return itens.filter(item => ativos.every(def => passa(item, def, estado[def.id])));
}

/**
 * Valores distintos da coluna, como no Excel: só os das linhas que sobram com os filtros das OUTRAS colunas.
 * Valores já marcados nesta coluna continuam na lista mesmo que outro filtro os tenha escondido,
 * para a pessoa conseguir desmarcá-los.
 */
export function opcoesDaColuna<T>(itens: T[], defs: ColumnFilterDef<T>[], estado: ColumnFilterState, colunaId: string) {
  const def = defs.find(d => d.id === colunaId);
  if (!def) return [];
  const ordem = new Map<string, string | number>();
  for (const item of aplicarFiltros(itens, defs, estado, colunaId)) {
    for (const valor of def.values(item)) {
      if (!ordem.has(valor)) ordem.set(valor, def.sortKey ? def.sortKey(item) : valor);
    }
  }
  const atual = estado[colunaId];
  if (atual?.kind === "list") {
    for (const valor of atual.selected) if (!ordem.has(valor)) ordem.set(valor, valor);
  }
  return [...ordem.entries()]
    .sort(([a, ka], [b, kb]) => {
      if (typeof ka === "number" && typeof kb === "number" && ka !== kb) return ka - kb;
      if (typeof ka === "string" && typeof kb === "string" && ka !== kb) return ka.localeCompare(kb, "pt-BR", { numeric: true });
      return a.localeCompare(b, "pt-BR", { numeric: true });
    })
    .map(([valor]) => valor);
}

export function quantidadeDeFiltrosAtivos(estado: ColumnFilterState) {
  return Object.keys(estado).length;
}
