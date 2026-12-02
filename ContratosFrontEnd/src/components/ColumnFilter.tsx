"use client";

import { normalizar, type ColumnFilterKind, type ColumnFilterValue } from "@/lib/columnFilters";
import FilterAltIcon from "@mui/icons-material/FilterAlt";
import FilterAltOutlinedIcon from "@mui/icons-material/FilterAltOutlined";
import SearchIcon from "@mui/icons-material/Search";
import { Box, Button, Checkbox, Divider, FormControlLabel, IconButton, InputAdornment, Popover, Stack, TextField, Tooltip, Typography } from "@mui/material";
import { useState } from "react";

type Props = {
  label: string;
  kind: ColumnFilterKind;
  /** Valores possíveis (só para "list"), já na ordem em que devem aparecer. */
  options?: string[];
  value: ColumnFilterValue | undefined;
  /** null remove o filtro da coluna. */
  onChange: (value: ColumnFilterValue | null) => void;
};

/** Título da coluna com o funil do filtro, no estilo do Excel. */
export default function ColumnFilter({ label, kind, options = [], value, onChange }: Props) {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const [busca, setBusca] = useState("");
  const [marcados, setMarcados] = useState<Set<string>>(new Set());
  const [termo, setTermo] = useState("");
  const ativo = Boolean(value);

  function abrir(event: React.MouseEvent<HTMLElement>) {
    setBusca("");
    // Sem filtro, tudo começa marcado, como no Excel.
    setMarcados(new Set(value?.kind === "list" ? value.selected : options));
    setTermo(value?.kind === "text" ? value.term : "");
    setAnchor(event.currentTarget);
  }

  const visiveis = busca ? options.filter(opcao => normalizar(opcao).includes(normalizar(busca))) : options;
  const todosVisiveisMarcados = visiveis.length > 0 && visiveis.every(opcao => marcados.has(opcao));
  const algumVisivelMarcado = visiveis.some(opcao => marcados.has(opcao));

  function alternar(opcao: string) {
    setMarcados(atual => {
      const novo = new Set(atual);
      if (novo.has(opcao)) novo.delete(opcao); else novo.add(opcao);
      return novo;
    });
  }

  function alternarVisiveis() {
    setMarcados(atual => {
      const novo = new Set(atual);
      visiveis.forEach(opcao => todosVisiveisMarcados ? novo.delete(opcao) : novo.add(opcao));
      return novo;
    });
  }

  function aplicar() {
    if (kind === "text") {
      onChange(termo.trim() ? { kind: "text", term: termo.trim() } : null);
    } else {
      // Com a busca preenchida, vale o que está marcado entre os valores visíveis (igual ao Excel).
      const escolhidos = options.filter(opcao => marcados.has(opcao) && (!busca || visiveis.includes(opcao)));
      onChange(escolhidos.length === options.length ? null : { kind: "list", selected: escolhidos });
    }
    setAnchor(null);
  }

  function limpar() {
    onChange(null);
    setAnchor(null);
  }

  const podeAplicar = kind === "text" || options.some(opcao => marcados.has(opcao) && (!busca || visiveis.includes(opcao)));

  return <>
    <Stack direction="row" alignItems="center" spacing={.25} sx={{ whiteSpace: "nowrap" }}>
      <span>{label}</span>
      <Tooltip title={ativo ? `Filtro ativo em ${label}` : `Filtrar ${label}`}>
        <IconButton size="small" onClick={abrir} color={ativo ? "primary" : "default"} aria-label={`Filtrar ${label}`}>
          {ativo ? <FilterAltIcon fontSize="small" /> : <FilterAltOutlinedIcon fontSize="small" />}
        </IconButton>
      </Tooltip>
    </Stack>

    <Popover open={Boolean(anchor)} anchorEl={anchor} onClose={() => setAnchor(null)}
      anchorOrigin={{ vertical: "bottom", horizontal: "left" }}>
      <Box sx={{ width: 300, p: 2 }}>
        <Typography variant="subtitle2" gutterBottom>{label}</Typography>

        {kind === "text" ?
          <TextField autoFocus fullWidth size="small" placeholder="Contém..." value={termo}
            onChange={event => setTermo(event.target.value)}
            onKeyDown={event => { if (event.key === "Enter") aplicar(); }} />
          : <>
            <TextField autoFocus fullWidth size="small" placeholder="Pesquisar" value={busca}
              onChange={event => setBusca(event.target.value)}
              slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
            <FormControlLabel sx={{ mt: 1, ml: 0 }} label={busca ? "Selecionar resultados" : "Selecionar tudo"}
              control={<Checkbox size="small" checked={todosVisiveisMarcados}
                indeterminate={algumVisivelMarcado && !todosVisiveisMarcados} onChange={alternarVisiveis} />} />
            <Divider />
            <Box sx={{ maxHeight: 280, overflowY: "auto", py: .5 }}>
              {visiveis.map(opcao =>
                <FormControlLabel key={opcao} sx={{ display: "flex", ml: 0, mr: 0 }}
                  label={<Typography variant="body2">{opcao}</Typography>}
                  control={<Checkbox size="small" checked={marcados.has(opcao)} onChange={() => alternar(opcao)} />} />)}
              {visiveis.length === 0 &&
                <Typography variant="body2" color="text.secondary" sx={{ py: 1 }}>Nenhum valor encontrado.</Typography>}
            </Box>
          </>}

        <Stack direction="row" justifyContent="space-between" mt={1.5}>
          <Button size="small" onClick={limpar} disabled={!ativo}>Limpar filtro</Button>
          <Button size="small" variant="contained" onClick={aplicar} disabled={!podeAplicar}>Aplicar</Button>
        </Stack>
      </Box>
    </Popover>
  </>;
}
