"use client"

import { getJson } from "@/lib/api";
import { formatDocumento, isValidDocumento, normalizeDocumento, rotuloDocumento } from "@/lib/formatters";
import { faixaDeLancamento } from "@/lib/vigencia";
import { Contract, LancamentoForaDaFaixa, User } from "@/types";
import { Box, Button, Dialog, DialogActions, DialogContent, DialogTitle, FormControl, FormHelperText, InputLabel, MenuItem, OutlinedInput, Select, TextField, Typography } from "@mui/material";
import { FormEvent, useEffect, useMemo, useState } from "react";

type ContractForm<TValue extends string | number> = {
    numberContract: string;
    numberProcess: string;
    object: string;
    company: string;
    cnpj: string;
    valueGlobal: TValue;
    valueMensal: TValue;
    startDate: string;
    endDate: string;
    font: string;
    ta: string;
    fiscalIds: number[];
    seiProcessNumber: string;
    maxExtensionMonths: TValue | null;
    simplesNacional: boolean;
};

export type ContractFormState = ContractForm<string>;

export type ContractFormPayload = ContractForm<number>;

type ContractFormDialogProps = {
    open: boolean;
    contract: Contract | null;
    users: User[];
    onClose: () => void;
    isAdmin: boolean;
    onSubmit: (payload: ContractFormPayload) => Promise<void>;
    onError: (message: string) => void;
};

// LC-10: quantos lançamentos afetados a confirmação lista; o resto vira "e mais N".
const MAX_AFETADOS_LISTADOS = 5;

const competenciaLabel = (value: string) => `${value.slice(5, 7)}/${value.slice(0, 4)}`;

const motivoLabel = (item: LancamentoForaDaFaixa) =>
    item.competenciaFora && item.parcelaFora ? "competência e parcela fora da vigência"
        : item.competenciaFora ? "competência fora da vigência" : "parcela fora da vigência";

const today = () => new Date().toISOString().slice(0, 10);

// O TA é guardado só como número ("1", "2"; legado "03"): "03" precisa virar "3" para casar com a opção do select.
const normalizeTa = (ta: string | null) => (!ta ? "" : /^\d+$/.test(ta) ? String(Number(ta)) : ta);

const emptyForm = (): ContractFormState => ({
    numberContract: "",
    numberProcess: "",
    object: "",
    company: "",
    cnpj: "",
    valueGlobal: "",
    valueMensal: "",
    startDate: today(),
    endDate: today(),
    font: "",
    ta: "",
    fiscalIds: [],
    seiProcessNumber: "",
    maxExtensionMonths: null,
    simplesNacional: false,
});

export default function ContractFormDialog({ open, contract, users, isAdmin, onClose, onSubmit, onError }: ContractFormDialogProps) {
    const [form, setForm] = useState<ContractFormState>(emptyForm());
    const [fiscalError, setFiscalError] = useState("");
    const [saving, setSaving] = useState(false);
    // CPF (11) ou CNPJ (14): enquanto digita não mostra erro nem máscara; valida e formata ao sair do campo ou ao salvar.
    const [documentoTouched, setDocumentoTouched] = useState(false);
    const documentoTamanho = normalizeDocumento(form.cnpj).length;
    const documentoError = !documentoTouched || documentoTamanho === 0 || isValidDocumento(form.cnpj)
        ? ""
        : (documentoTamanho === 11 || documentoTamanho === 14
            ? `${rotuloDocumento(form.cnpj)} inválido`
            : "Informe um CPF (11 dígitos) ou um CNPJ (14 caracteres)");
    // Confirmação única antes de salvar: ST-10 (cancelar renovação, só Administrador) e/ou LC-10 (lançamentos fora da nova vigência).
    const [confirmation, setConfirmation] = useState<{ cancelRenewal: boolean; afetados: LancamentoForaDaFaixa[] } | null>(null);
    // ST-10: com a renovação em andamento só o Administrador mexe nas datas, e mexer no fim cancela a renovação.
    const renewalInProgress = contract?.status === "EMAIL_ENVIADO" || contract?.status === "RENOVACAO_ABERTA_SEI";
    const datesLocked = renewalInProgress && !isAdmin;
    const willCancelRenewal = renewalInProgress && isAdmin && contract !== null && form.endDate !== contract.endDate;
    const profileLabels: Record<User["perfil"], string> = {
        ADMIN: "Administrador", CONTROLE_INTERNO: "Controle Interno", FISCAL: "Fiscal",
    };

    useEffect(() => {
        if (!open) {
            return;
        }
        setFiscalError("");
        setConfirmation(null);
        setDocumentoTouched(false);

        if (!contract) {
            setForm(emptyForm());
            return;
        }
        setForm({
            numberContract: contract.numberContract,
            numberProcess: contract.numberProcess,
            object: contract.object,
            company: contract.company,
            cnpj: formatDocumento(contract.cnpj),
            valueGlobal: String(contract.valueGlobal),
            valueMensal: String(contract.valueMensal),
            startDate: contract.startDate,
            endDate: contract.endDate,
            font: contract.font ?? "",
            ta: normalizeTa(contract.ta),
            fiscalIds: contract.fiscais.map(fiscais => fiscais.id),
            seiProcessNumber: contract.seiProcessNumber,
            maxExtensionMonths: contract.maxExtensionMonths !== null ? String(contract.maxExtensionMonths) : null,
            simplesNacional: contract.simplesNacional,
        });
    }, [open, contract])

    function field<K extends keyof ContractFormState>(key: K, value: ContractFormState[K]) {
        setForm(current => ({
            ...current,
            [key]: value
        }));
    }
    const availableUsers = useMemo(
        () =>
            users.filter(
                user =>
                    user.perfil === "FISCAL" ||
                    form.fiscalIds.includes(user.id),
            ),
        [users, form.fiscalIds],
    );

    async function handleSubmit(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();

        if (!isValidDocumento(form.cnpj)) {
            setDocumentoTouched(true);
            field("cnpj", formatDocumento(form.cnpj));
            onError("CPF ou CNPJ inválido");
            return;
        }

        if (form.fiscalIds.length === 0) {
            setFiscalError("Selecione pelo menos um fiscal responsável");
            return;
        }

        setFiscalError("");

        // LC-10: mudou a vigência de um contrato existente? Pergunta ao backend (só consulta) quais lançamentos ficam fora.
        let afetados: LancamentoForaDaFaixa[] = [];
        if (contract && (form.startDate !== contract.startDate || form.endDate !== contract.endDate) && form.endDate >= form.startDate) {
            setSaving(true);
            try {
                afetados = await getJson<LancamentoForaDaFaixa[]>(
                    `/contracts/${contract.id}/lancamentos/fora-da-faixa?startDate=${form.startDate}&endDate=${form.endDate}`);
            } catch {
                onError("Não foi possível verificar os lançamentos financeiros. Tente novamente.");
                return;
            } finally {
                setSaving(false);
            }
        }

        if (willCancelRenewal || afetados.length > 0) {
            setConfirmation({ cancelRenewal: willCancelRenewal, afetados });
            return;
        }

        await save();
    }

    async function save() {
        setSaving(true);

        try {
            await onSubmit({
                ...form,
                valueGlobal: Number(form.valueGlobal),
                valueMensal: Number(form.valueMensal),
                maxExtensionMonths: form.maxExtensionMonths === "" || form.maxExtensionMonths === null ? null : Number(form.maxExtensionMonths)
            });
        } finally {
            setSaving(false);
        }
    }

    return (
        <Dialog
            open={open}
            onClose={onClose}
            fullWidth
            maxWidth="md"
        >
            <form onSubmit={handleSubmit}>

                <DialogTitle>
                    {contract ? "Editar contrato" : "Novo contrato"}
                </DialogTitle>

                <DialogContent>
                    <Box sx={{ display: "grid", gridTemplateColumns: { xs: "1fr", sm: "repeat(4, 1fr)" }, gap: 2, pt: 1 }}>
                        <TextField label="Contrato" value={form.numberContract} onChange={e => field("numberContract", e.target.value)} required sx={{ gridColumn: { sm: "span 2" } }} />
                        <TextField label="Número do processo" value={form.numberProcess} onChange={e => field("numberProcess", e.target.value)} required sx={{ gridColumn: { sm: "span 2" } }} />
                        <TextField label="Objeto do contrato" value={form.object}
                            onChange={e => field("object", e.target.value)} required multiline minRows={3} sx={{ gridColumn: "1 / -1" }}
                        />
                        <TextField label="Empresa" value={form.company} onChange={e => field("company", e.target.value)} required sx={{ gridColumn: { sm: "span 2" } }} />
                        <TextField label="CNPJ/CPF" value={form.cnpj}
                            onChange={e => { setDocumentoTouched(false); field("cnpj", normalizeDocumento(e.target.value)); }} required
                            onFocus={() => field("cnpj", normalizeDocumento(form.cnpj))}
                            onBlur={() => { setDocumentoTouched(true); field("cnpj", formatDocumento(form.cnpj)); }}
                            error={documentoError !== ""} helperText={documentoError || undefined}
                            slotProps={{ htmlInput: { inputMode: "text", maxLength: 18 } }}
                            sx={{ gridColumn: { sm: "span 2" } }}
                        />
                        <TextField label="Nº Processo SEI" value={form.seiProcessNumber} onChange={e => field("seiProcessNumber", e.target.value)} required sx={{ gridColumn: { sm: "span 2" } }} />
                        <TextField label="Início da vigência" value={form.startDate} onChange={e => field("startDate", e.target.value)}
                            type="date" required disabled={datesLocked} slotProps={{ inputLabel: { shrink: true } }} sx={{ gridColumn: { sm: "span 2" } }}
                            helperText={datesLocked ? "Com a renovação em andamento, só o Administrador altera as datas." : undefined}
                        />
                        <TextField label="Fim da vigência" value={form.endDate} onChange={e => field("endDate", e.target.value)}
                            type="date" required disabled={datesLocked} slotProps={{ inputLabel: { shrink: true } }} sx={{ gridColumn: { sm: "span 2" } }}
                            color={willCancelRenewal ? "warning" : undefined} focused={willCancelRenewal || undefined}
                            helperText={willCancelRenewal ? "Mudar o fim da vigência cancela a renovação em andamento." : undefined}
                        />

                        {/* linha densa: campos curtos, sem span explícito = 1 coluna de 4 cada */}

                        <TextField label="Valor global" value={form.valueGlobal} onChange={e => field("valueGlobal", e.target.value)}
                            type="number" required slotProps={{ htmlInput: { min: 0, step: ".01" } }}
                        />
                        <TextField label="Valor mensal" value={form.valueMensal} onChange={e => field("valueMensal", e.target.value)}
                            type="number" required slotProps={{ htmlInput: { min: 0, step: ".01" } }}
                        />
                        <TextField label="Limite de prorrogação (meses)" value={form.maxExtensionMonths} onChange={e => field("maxExtensionMonths", e.target.value)}
                            type="number" slotProps={{ htmlInput: { min: 0, step: "1" } }}
                        />
                        <TextField select label="Termo aditivo" value={form.ta} onChange={e => field("ta", e.target.value)}>
                            <MenuItem value="">Sem TA</MenuItem>
                            {/* Cada Termo Aditivo registrado aumenta o número; o select cresce junto e nunca esconde o valor atual. */}
                            {Array.from({ length: Math.max(10, Number(form.ta) || 0) }, (_, index) => index + 1)
                                .map(value => <MenuItem key={value} value={String(value)}>TA {value}</MenuItem>)}
                            {form.ta && !/^\d+$/.test(form.ta) && <MenuItem value={form.ta}>{form.ta}</MenuItem>}
                        </TextField>

                        <TextField label="Fonte de recurso" value={form.font} onChange={e => field("font", e.target.value)} sx={{ gridColumn: { sm: "span 2" } }} />
                        <TextField select label="Optante pelo Simples Nacional" value={form.simplesNacional ? "sim" : "nao"}
                            onChange={e => field("simplesNacional", e.target.value === "sim")} required sx={{ gridColumn: { sm: "span 2" } }}>
                            <MenuItem value="sim">Sim</MenuItem>
                            <MenuItem value="nao">Não</MenuItem>
                        </TextField>



                        <FormControl required error={Boolean(fiscalError)} sx={{ gridColumn: { sm: "1 / -1" } }}>
                            <InputLabel id="fiscais-label">Fiscais responsáveis
                            </InputLabel>
                            <Select labelId="fiscais-label" multiple value={form.fiscalIds}
                                onChange={event => {
                                    field("fiscalIds", event.target.value as number[]);
                                    setFiscalError("");
                                }}
                                input={<OutlinedInput label="Fiscais responsáveis" />}
                                renderValue={selected =>
                                    selected.map(id => {
                                        const user = users.find(item => item.id === id);
                                        if (!user) {
                                            return `Usuário ${id}` //caso venaha um id maluco doido
                                        }
                                        return user.perfil === "FISCAL" ? user.name : `${user.name} (histórico)`
                                    }).join(", ")}
                            >

                                {availableUsers.map(user => {
                                    const historical = user.perfil !== "FISCAL";
                                    return (
                                        <MenuItem key={user.id} value={user.id}>
                                            <Box sx={{ display: "flex", flexDirection: "column" }}>
                                                <Typography>
                                                    {user.name}
                                                </Typography>
                                                <Typography
                                                    variant="caption"
                                                    color={historical ? "warning.main" : "text.secondary"}
                                                >
                                                    {user.sector?.name ?? "Sem setor"}

                                                    {historical &&
                                                        ` • Histórico — perfil atual: ${profileLabels[user.perfil]}`}
                                                </Typography>
                                            </Box>
                                        </MenuItem>
                                    );
                                })}
                            </Select>
                            <FormHelperText>{fiscalError}</FormHelperText>
                        </FormControl>
                    </Box>
                </DialogContent>
                <DialogActions sx={{ p: 3 }}>
                    <Button type="button" onClick={onClose} disabled={saving}>
                        Cancelar
                    </Button>

                    <Button type="submit" variant="contained" disabled={saving}>
                        {saving ? "Salvando..." : "Salvar contrato"}
                    </Button>
                </DialogActions>
            </form>

            <Dialog open={confirmation !== null} onClose={() => setConfirmation(null)} maxWidth="sm" fullWidth>
                <DialogTitle>Confirmar alterações</DialogTitle>
                <DialogContent>
                    {confirmation?.cancelRenewal && (
                        <Typography sx={{ mb: 2 }}>
                            Alterar o fim da vigência cancela a renovação em andamento: as confirmações de interesse dos fiscais e os
                            pareceres técnicos já registrados serão apagados e o status será recalculado pela nova data. Os documentos
                            gerados e os anexos continuam.
                        </Typography>
                    )}
                    {confirmation && confirmation.afetados.length > 0 && (
                        <>
                            <Typography>
                                {confirmation.afetados.length === 1
                                    ? "1 lançamento financeiro ficará fora"
                                    : `${confirmation.afetados.length} lançamentos financeiros ficarão fora`}
                                {" "}da nova vigência ({faixaDeLancamento(form.startDate, form.endDate).inicioLabel} a {faixaDeLancamento(form.startDate, form.endDate).fimLabel}).
                                Eles continuam no sistema, mas só poderão ser editados depois de corrigidos:
                            </Typography>
                            <Box component="ul" sx={{ my: 1, pl: 3 }}>
                                {confirmation.afetados.slice(0, MAX_AFETADOS_LISTADOS).map(item => (
                                    <li key={item.id}>
                                        <Typography variant="body2">
                                            NF {item.notaFiscal} — competência {competenciaLabel(item.competencia)}
                                            {item.parcela ? `, parcela ${item.parcela}` : ""} ({motivoLabel(item)})
                                        </Typography>
                                    </li>
                                ))}
                                {confirmation.afetados.length > MAX_AFETADOS_LISTADOS && (
                                    <li><Typography variant="body2">e mais {confirmation.afetados.length - MAX_AFETADOS_LISTADOS}</Typography></li>
                                )}
                            </Box>
                        </>
                    )}
                    <Typography sx={{ mt: 1 }}>Deseja salvar mesmo assim?</Typography>
                </DialogContent>
                <DialogActions sx={{ p: 3 }}>
                    <Button type="button" onClick={() => setConfirmation(null)}>Voltar</Button>
                    <Button type="button" variant="contained" color="warning"
                        onClick={() => { setConfirmation(null); void save(); }}>
                        Salvar mesmo assim
                    </Button>
                </DialogActions>
            </Dialog>
        </Dialog >
    )
}
