"use client";

import ConfirmDialog from "@/components/ConfirmDialog";
import AmendmentDialog from "@/components/contracts/AmendmentDialog";
import CloseContractDialog from "@/components/contracts/CloseContractDialog";
import ContractAttachmentsDialog from "@/components/contracts/ContractAttachmentsDialog";
import ContractDetailsDrawer from "@/components/contracts/ContractDetailsDrawer";
import ContractFinancialDrawer from "@/components/contracts/ContractFinancialDrawer";
import ContractFormDialog, { ContractFormPayload } from "@/components/contracts/ContractFormDialog";
import ContractNotificationsDrawer from "@/components/contracts/ContractNotificationsDrawer";
import ContractTimelineDialog from "@/components/contracts/ContractTimelineDialog";
import GeneratedDocumentsDialog from "@/components/contracts/GeneratedDocumentsDialog";
import InterestEmailDialog from "@/components/contracts/InterestEmailDialog";
import SupplierMaskDialog from "@/components/contracts/SupplierMaskDialog";
import TechnicalOpinionDialog from "@/components/contracts/TechnicalOpinionDialog";
import VigenciaChip from "@/components/contracts/VigenciaChip";
import ColumnFilter from "@/components/ColumnFilter";
import { useAuth } from "@/components/DashboardShell";
import { Feedback, PageLoading } from "@/components/Feedback";
import PageHeader from "@/components/PageHeader";
import { deleteJson, getJson, postJson, putJson } from "@/lib/api";
import { aplicarFiltros, opcoesDaColuna, quantidadeDeFiltrosAtivos, type ColumnFilterDef, type ColumnFilterState, type ColumnFilterValue } from "@/lib/columnFilters";
import { formatDocumento } from "@/lib/formatters";
import { estaVencido } from "@/lib/vigencia";
import type { Contract, ContractStatus, User } from "@/types";
import { VisibilityOutlined } from "@mui/icons-material";
import DeleteOutlineIcon from "@mui/icons-material/DeleteOutline";
import EditOutlinedIcon from "@mui/icons-material/EditOutlined";
import FilterAltOffOutlinedIcon from "@mui/icons-material/FilterAltOffOutlined";
import SearchIcon from "@mui/icons-material/Search";
import { Alert, Box, Button, Chip, ChipProps, IconButton, InputAdornment, Paper, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TablePagination, TableRow, TextField, Tooltip, Typography } from "@mui/material";
import { useEffect, useMemo, useState } from "react";

const today = () => new Date().toISOString().slice(0, 10);
const money = new Intl.NumberFormat("pt-BR", { style: "currency", currency: "BRL" });
const date = (value: string) => new Intl.DateTimeFormat("pt-BR", { timeZone: "UTC" }).format(new Date(`${value}T00:00:00Z`));


// Coluna de ações fixa na borda direita: a tabela é larga e rola na horizontal,
// e sem isso os botões ficam fora da área visível.
const stickyActions = {
  position: "sticky",
  right: 0,
  zIndex: 2,
  boxShadow: "-8px 0 8px -8px rgba(15, 23, 42, 0.18)",
} as const;

const contractStatusPresentation: Record<ContractStatus, { label: string; color: ChipProps["color"] }> = {
  EM_VIGENCIA: {
    label: "Em vigência",
    color: "success",
  },
  AGUARDANDO_EMAIL_INTERESSE: {
    label: "Aguardando e-mail de interesse",
    color: "warning",
  },
  EMAIL_ENVIADO: {
    label: "E-mail enviado",
    color: "info",
  },
  RENOVACAO_ABERTA_SEI: {
    label: "Renovação aberta no SEI",
    color: "secondary",
  },
  ENCERRADO: {
    label: "Encerrado",
    color: "default",
  },
}
function statusPresentation(contract: Contract) {
  if (contract.status === "EM_VIGENCIA" && estaVencido(contract.endDate)) {
    return { label: "Vencido", color: "error" } as { label: string; color: ChipProps["color"] };
  }
  return contractStatusPresentation[contract.status];
}

const limiteLabel = (contract: Contract) => contract.maxExtensionMonths === null
  ? "Sem limite"
  : `${contract.maxExtensionMonths} ${contract.maxExtensionMonths === 1 ? "mês" : "meses"}`;

// Filtros por coluna (estilo Excel). A ordem segue a dos cabeçalhos da tabela.
const columnDefs: ColumnFilterDef<Contract>[] = [
  { id: "contrato", kind: "list", values: c => [c.numberContract] },
  { id: "sei", kind: "list", values: c => [c.seiProcessNumber?.trim() || "(vazio)"] },
  { id: "objeto", kind: "text", values: c => [c.object, c.numberProcess] },
  { id: "empresa", kind: "list", values: c => [c.company] },
  { id: "valores", kind: "list", values: c => [`Global: ${money.format(c.valueGlobal)}`], sortKey: c => Number(c.valueGlobal) },
  { id: "limite", kind: "list", values: c => [limiteLabel(c)], sortKey: c => c.maxExtensionMonths ?? -1 },
  { id: "fiscais", kind: "list", values: c => c.fiscais.length ? c.fiscais.map(f => f.name) : ["Não definido"] },
  { id: "vigencia", kind: "list", values: c => [`Fim em ${c.endDate.slice(5, 7)}/${c.endDate.slice(0, 4)}`], sortKey: c => c.endDate.slice(0, 7) },
  { id: "fonte", kind: "text", values: c => [c.font ?? "", c.ta ? `TA ${c.ta}` : "Sem TA"] },
  { id: "simples", kind: "list", values: c => [c.simplesNacional ? "Sim" : "Não"] },
  { id: "status", kind: "list", values: c => [statusPresentation(c).label] },
];
const columnLabels: Record<string, string> = {
  contrato: "Contrato", sei: "Número SEI", objeto: "Objeto / processo", empresa: "Empresa", valores: "Valores",
  limite: "Limite de Prorrogação", fiscais: "Fiscais", vigencia: "Vigência", fonte: "Fonte / TA",
  simples: "Simples Nacional", status: "Status",
};

export default function ContractsPage() {
  const auth = useAuth();
  const canManageContracts = auth.perfil === "ADMIN" || auth.perfil === "CONTROLE_INTERNO";
  const isAdmin = auth.perfil === "ADMIN";
  const [contracts, setContracts] = useState<Contract[]>([]);
  const [users, setUsers] = useState<User[]>([]);
  const [loading, setLoading] = useState(true);
  const [search, setSearch] = useState("");
  const [columnFilters, setColumnFilters] = useState<ColumnFilterState>({});
  const [page, setPage] = useState(0);
  const [rowsPerPage, setRowsPerPage] = useState(10);
  const [open, setOpen] = useState(false);
  const [editing, setEditing] = useState<Contract | null>(null);
  const [removing, setRemoving] = useState<Contract | null>(null);
  const [feedback, setFeedback] = useState({ message: "", error: false });
  const [emailContract, setEmailContract] = useState<Contract | null>(null);
  const [opinionContract, setOpinionContract] = useState<Contract | null>(null);
  const [maskContract, setMaskContract] = useState<Contract | null>(null);
  const [amendmentContract, setAmendmentContract] = useState<Contract | null>(null);
  const [documentsContract, setDocumentsContract] = useState<Contract | null>(null);
  const [attachmentsContract, setAttachmentsContract] = useState<Contract | null>(null);
  const [financialContract, setFinancialContract] = useState<Contract | null>(null);
  const [notificationsContract, setNotificationsContract] = useState<Contract | null>(null);
  const [timelineContract, setTimelineContract] = useState<Contract | null>(null);
  const [closingContract, setClosingContract] = useState<Contract | null>(null);
  const [reopening, setReopening] = useState<Contract | null>(null);
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [detailsId, setDetailsId] = useState<number | null>(null);
  // Deriva do array para o painel refletir o status atualizado depois de cada ação (load()).
  const detailsContract = contracts.find(item => item.id === detailsId) ?? null;

  async function load() {
    try {
      const contractPath = canManageContracts ? "/contracts" : "/contracts/mine";
      const [contractData, userData] = await Promise.all([
        getJson<Contract[]>(contractPath),
        canManageContracts ? getJson<User[]>("/users") : Promise.resolve([] as User[]),
      ]);
      setContracts(contractData); setUsers(userData);
    } catch (error) { setFeedback({ message: error instanceof Error ? error.message : "Erro ao carregar dados", error: true }); }
    finally { setLoading(false); }
  }
  useEffect(() => { void load(); }, []);

  const bySearch = useMemo(() => {
    const term = search.trim().toLocaleLowerCase("pt-BR");
    if (!term) return contracts;
    return contracts.filter(item => [item.numberContract, item.numberProcess, item.object, item.company, item.cnpj,
    formatDocumento(item.cnpj),
    ...item.fiscais.map(f => f.name)].some(value => value.toLocaleLowerCase("pt-BR").includes(term)));
  }, [contracts, search]);
  // Busca geral E filtros de coluna. As listas dos filtros saem de bySearch (em cascata, como no Excel).
  const filtered = useMemo(() => aplicarFiltros(bySearch, columnDefs, columnFilters), [bySearch, columnFilters]);
  const activeFilters = quantidadeDeFiltrosAtivos(columnFilters);

  function setColumnFilter(id: string, value: ColumnFilterValue | null) {
    setColumnFilters(previous => {
      const next = { ...previous };
      if (value) next[id] = value; else delete next[id];
      return next;
    });
    setPage(0);
  }

  function header(id: string) {
    const def = columnDefs.find(d => d.id === id)!;
    return <TableCell key={id}>
      <ColumnFilter label={columnLabels[id]} kind={def.kind} value={columnFilters[id]}
        options={def.kind === "list" ? opcoesDaColuna(bySearch, columnDefs, columnFilters, id) : undefined}
        onChange={value => setColumnFilter(id, value)} />
    </TableCell>;
  }

  // Paginação no cliente (a lista inteira já vem do servidor). A página mostrada nunca passa da última:
  // se a busca encolher a lista ou o último item da última página for excluído, a tela recua sozinha.
  const lastPage = Math.max(0, Math.ceil(filtered.length / rowsPerPage) - 1);
  const currentPage = Math.min(page, lastPage);
  const paged = useMemo(() => filtered.slice(currentPage * rowsPerPage, currentPage * rowsPerPage + rowsPerPage),
    [filtered, currentPage, rowsPerPage]);

  // Encerrados não contam como vigentes, não entram no aviso de vencimento nem no valor mensal.
  const abertos = contracts.filter(item => item.status !== "ENCERRADO");
  const active = abertos.filter(item => item.endDate >= today()).length;
  const expiring = abertos.filter(item => { const days = (new Date(item.endDate).getTime() - Date.now()) / 86400000; return days >= 0 && days <= 60; }).length;
  const monthly = abertos.reduce((sum, item) => sum + Number(item.valueMensal), 0);

  function create() {
    setEditing(null);
    setOpen(true);
  }
  function edit(item: Contract) {
    setEditing(item);
    setOpen(true)
  }

  async function saveContract(payload: ContractFormPayload) {
    try {
      if (editing) {
        await putJson(`/contracts/${editing.id}`, payload);
      } else {
        await postJson("/contracts", payload);
      }

      setOpen(false);

      setFeedback({
        message: editing ? "Contrato atualizado" : "Contrato criado",
        error: false,
      });

      await load();
    } catch (error) {
      setFeedback({
        message:
          error instanceof Error
            ? error.message
            : "Erro ao salvar contrato",
        error: true,
      });
    }
  }
  async function reopen() {
    if (!reopening) return;
    try {
      await postJson(`/contracts/${reopening.id}/reopen`);
      setReopening(null);
      setFeedback({ message: "Contrato reaberto", error: false });
      await load();
    } catch (error) { setFeedback({ message: error instanceof Error ? error.message : "Erro ao reabrir", error: true }); }
  }

  async function remove() {
    if (!removing) return;
    try { await deleteJson(`/contracts/${removing.id}`); setRemoving(null); setFeedback({ message: "Contrato excluído", error: false }); await load(); }
    catch (error) { setFeedback({ message: error instanceof Error ? error.message : "Erro ao excluir", error: true }); }
  }

  return <>
    <PageHeader title="Contratos" subtitle="" action={canManageContracts ? "Novo contrato" : undefined} onAction={create} />
    <Box sx={{ display: "grid", gridTemplateColumns: { xs: "1fr", sm: "repeat(3, 1fr)" }, gap: 2, mb: 3 }}>
      {[{ label: "Total de contratos", value: contracts.length }, { label: "Contratos vigentes", value: active },
      { label: "Valor mensal", value: money.format(monthly) }].map(card =>
        <Paper key={card.label}
          variant="outlined" sx={{ p: 2.5 }}><Typography color="text.secondary" variant="body2">{card.label}
          </Typography>
          <Typography variant="h5" fontWeight={800} mt={.5}>{card.value}</Typography>
        </Paper>)}
    </Box>
    {expiring > 0 && <Alert severity="warning" sx={{ mb: 2 }}>{expiring} contrato(s) encerram nos próximos 60 dias.</Alert>}
    <Paper variant="outlined" sx={{ overflow: "hidden" }}>
      <Stack direction={{ xs: "column", sm: "row" }} spacing={1.5} alignItems={{ sm: "center" }} p={2}>
        <TextField value={search} onChange={event => { setSearch(event.target.value); setPage(0); }}
          placeholder="Buscar contrato, empresa, processo ou fiscal" fullWidth
          slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon /></InputAdornment> } }} />
        {activeFilters > 0 &&
          <Button variant="outlined" startIcon={<FilterAltOffOutlinedIcon />} sx={{ flexShrink: 0 }}
            onClick={() => { setColumnFilters({}); setPage(0); }}>
            Limpar filtros ({activeFilters})
          </Button>}
      </Stack>
      {loading ? <PageLoading /> :
        <TableContainer>
          <Table sx={{ minWidth: 1700 }}>
            <TableHead>
              <TableRow>
                {columnDefs.map(def => header(def.id))}
                <TableCell align="right" sx={stickyActions}>Ações</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {paged.map(item => {

                const status = statusPresentation(item)

                return (
                  <TableRow key={item.id} hover>
                    <TableCell>
                      <Typography fontWeight={700}>{item.numberContract}</Typography>
                      <Typography variant="caption" color="text.secondary">{formatDocumento(item.cnpj)}</Typography>
                    </TableCell>
                    <TableCell>
                      <Typography >{item.seiProcessNumber}</Typography>
                    </TableCell>
                    <TableCell sx={{ maxWidth: 260 }}>
                      <Tooltip title={item.object}>
                        <Typography noWrap>{item.object}</Typography>
                      </Tooltip>
                      <Typography variant="caption" color="text.secondary">Processo {item.numberProcess}</Typography>
                    </TableCell>
                    <TableCell>{item.company}</TableCell>
                    <TableCell>
                      <Typography variant="body2">Global: {money.format(item.valueGlobal)}</Typography>
                      <Typography variant="caption" color="text.secondary">Mensal: {money.format(item.valueMensal)}</Typography>
                    </TableCell>
                    <TableCell>
                      <Typography>{item.maxExtensionMonths === null ? " - " : limiteLabel(item)}</Typography>
                    </TableCell>
                    <TableCell><Stack direction="row" gap={.5} flexWrap="wrap">
                      {item.fiscais.length ? item.fiscais.map(fiscal => <Chip key={fiscal.id} label={fiscal.name} size="small" />) : <Typography variant="caption" color="text.secondary">Não definido</Typography>}
                    </Stack>
                    </TableCell>
                    <TableCell>
                      <Typography variant="body2">{date(item.startDate)} a</Typography>
                      <Typography variant="body2">{date(item.endDate)}</Typography>
                      {item.status !== "ENCERRADO" && <VigenciaChip endDate={item.endDate} />}
                    </TableCell>
                    {/* Fonte longa ("189905 NE 475/2025 - 150102 ...") fica numa linha só; o texto inteiro vai no tooltip e no painel. */}
                    <TableCell sx={{ maxWidth: 180 }}>
                      <Tooltip title={item.font ?? ""}>
                        <Typography variant="body2" noWrap>{item.font || "—"}</Typography>
                      </Tooltip>
                      {item.ta && <Chip label={`TA ${item.ta}`} size="small" sx={{ mt: .5 }} />}
                    </TableCell>
                    <TableCell>{item.simplesNacional ? "Sim" : "Não"}</TableCell>
                    <TableCell> <Chip label={status.label} color={status.color} size="small" /> </TableCell>

                    <TableCell align="right" sx={{ ...stickyActions, bgcolor: "background.paper" }}>
                      <Stack direction="row" spacing={0.25} justifyContent="flex-end">
                        <Tooltip title="Ver detalhes e ações">
                          <span>
                            <IconButton
                              aria-label="Ver detalhes e ações"
                              onClick={() => { setDetailsId(item.id); setDetailsOpen(true); }}
                            >
                              <VisibilityOutlined />
                            </IconButton>
                          </span>
                        </Tooltip>

                        {canManageContracts && item.status !== "ENCERRADO" &&
                          <Tooltip title="Editar">
                            <span>
                              <IconButton onClick={() => edit(item)}>
                                <EditOutlinedIcon />
                              </IconButton>
                            </span>
                          </Tooltip>

                        }
                        {isAdmin &&
                          <Tooltip title="Deletar contrato">
                            <span>
                              <IconButton color="error" onClick={() => setRemoving(item)}>
                                <DeleteOutlineIcon />
                              </IconButton>
                            </span>
                          </Tooltip>

                        }
                      </Stack>
                    </TableCell>
                  </TableRow>
                )
              }
              )}
              {filtered.length === 0 &&
                <TableRow>
                  <TableCell colSpan={columnDefs.length + 1} align="center" sx={{ py: 8, color: "text.secondary" }}>
                    {activeFilters > 0 ? "Nenhum contrato encontrado com esses filtros." : "Nenhum contrato encontrado."}
                  </TableCell>
                </TableRow>
              }
            </TableBody>
          </Table>
        </TableContainer>
      }
      {!loading && filtered.length > 0 &&
        <TablePagination
          component="div"
          count={filtered.length}
          page={currentPage}
          onPageChange={(_event, newPage) => setPage(newPage)}
          rowsPerPage={rowsPerPage}
          onRowsPerPageChange={event => { setRowsPerPage(parseInt(event.target.value, 10)); setPage(0); }}
          rowsPerPageOptions={[10, 25, 50]}
          labelRowsPerPage="Linhas por página"
          labelDisplayedRows={({ from: rowFrom, to: rowTo, count }) => `${rowFrom}–${rowTo} de ${count}`}
        />
      }
    </Paper>

    <ContractFormDialog
      open={open}
      contract={editing}
      users={users}
      isAdmin={isAdmin}
      onClose={() => setOpen(false)}
      onSubmit={saveContract}
      onError={message => setFeedback({ message, error: true })}
    />

    <ConfirmDialog open={Boolean(removing)} title="Excluir contrato?" text={`O contrato ${removing?.numberContract ?? ""} será removido permanentemente.`} onClose={() => setRemoving(null)} onConfirm={remove} />
    <Feedback message={feedback.message} error={feedback.error} onClose={() => setFeedback({ message: "", error: false })} />
    <InterestEmailDialog
      open={Boolean(emailContract)}
      contract={emailContract}
      onClose={() => setEmailContract(null)}
      onConfirmed={() => { setFeedback({ message: "Confirmação registrada", error: false }); void load(); }}
    />
    <TechnicalOpinionDialog
      open={Boolean(opinionContract)}
      contract={opinionContract}
      onClose={() => setOpinionContract(null)}
      onSubmitted={() => { setFeedback({ message: "Parecer enviado", error: false }); void load(); }}
    />
    <SupplierMaskDialog
      open={Boolean(maskContract)}
      contract={maskContract}
      onClose={() => setMaskContract(null)}
    />
    <GeneratedDocumentsDialog
      open={Boolean(documentsContract)}
      contract={documentsContract}
      onClose={() => setDocumentsContract(null)}
    />
    <ContractDetailsDrawer
      open={detailsOpen}
      contract={detailsContract}
      status={detailsContract ? statusPresentation(detailsContract) : null}
      canManage={canManageContracts}
      isAdmin={isAdmin}
      onClose={() => setDetailsOpen(false)}
      onEmail={setEmailContract}
      onOpinion={setOpinionContract}
      onMask={setMaskContract}
      onAmendment={setAmendmentContract}
      onDocuments={setDocumentsContract}
      onAttachments={setAttachmentsContract}
      onFinancial={setFinancialContract}
      onNotifications={setNotificationsContract}
      onTimeline={setTimelineContract}
      onCloseContract={setClosingContract}
      onReopen={setReopening}
    />
    <CloseContractDialog
      open={Boolean(closingContract)}
      contract={closingContract}
      onClose={() => setClosingContract(null)}
      onClosed={() => {
        setClosingContract(null);
        setFeedback({ message: "Contrato encerrado", error: false });
        void load();
      }}
    />
    <ConfirmDialog open={Boolean(reopening)} title="Reabrir contrato?" confirmLabel="Reabrir"
      text={`O contrato ${reopening?.numberContract ?? ""} volta para Em vigência (ou para Aguardando e-mail de interesse, se faltar menos de 6 meses para o fim) e pode ser editado de novo. A data e o motivo do encerramento ficam no histórico.`}
      onClose={() => setReopening(null)} onConfirm={reopen} />
    <AmendmentDialog
      open={Boolean(amendmentContract)}
      contract={amendmentContract}
      onClose={() => setAmendmentContract(null)}
      onRegistered={() => {
        setAmendmentContract(null);
        setFeedback({ message: "Termo Aditivo registrado. O contrato voltou para Em vigência.", error: false });
        void load();
      }}
    />
    <ContractFinancialDrawer
      open={Boolean(financialContract)}
      contract={financialContract}
      onClose={() => setFinancialContract(null)}
    />
    <ContractNotificationsDrawer
      open={Boolean(notificationsContract)}
      contract={notificationsContract}
      onClose={() => setNotificationsContract(null)}
    />
    <ContractTimelineDialog
      open={Boolean(timelineContract)}
      contract={timelineContract}
      onClose={() => setTimelineContract(null)}
    />
    <ContractAttachmentsDialog
      open={Boolean(attachmentsContract)}
      contract={attachmentsContract}
      canManage={canManageContracts}
      onClose={() => setAttachmentsContract(null)}
    />
  </>;
}
