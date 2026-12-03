"use client";

import { postJson } from "@/lib/api";
import type { Contract } from "@/types";
import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField } from "@mui/material";
import { FormEvent, useEffect, useState } from "react";

// Data de hoje no fuso de quem usa (o input date trabalha com yyyy-MM-dd).
const hoje = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
};

/** ENC-10: encerrar o contrato com data e motivo (Admin e Controle Interno). */
export default function CloseContractDialog({ open, contract, onClose, onClosed }: {
  open: boolean;
  contract: Contract | null;
  onClose: () => void;
  onClosed: () => void;
}) {
  const [closedAt, setClosedAt] = useState(hoje());
  const [reason, setReason] = useState("");
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!open) return;
    setClosedAt(hoje());
    setReason("");
    setError("");
  }, [open]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!contract) return;
    if (!reason.trim()) {
      setError("Informe o motivo do encerramento.");
      return;
    }
    setSaving(true);
    setError("");
    try {
      await postJson(`/contracts/${contract.id}/close`, { closedAt, reason: reason.trim() });
      onClosed();
    } catch (e) {
      setError(e instanceof Error ? e.message : "Não foi possível encerrar o contrato.");
    } finally {
      setSaving(false);
    }
  }

  return (
    <Dialog open={open} onClose={saving ? undefined : onClose} fullWidth maxWidth="sm">
      <form onSubmit={submit}>
        <DialogTitle>Encerrar contrato {contract?.numberContract}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} pt={1}>
            <Alert severity="warning">
              O contrato sai do ciclo de renovação: não pode mais ser editado, não recebe alertas de vencimento e as
              confirmações e pareceres em andamento são apagados. Lançamentos de notas, ateste e anexos continuam
              disponíveis. Só o Administrador pode reabrir.
            </Alert>
            <TextField label="Data do encerramento" type="date" value={closedAt} required
              onChange={e => setClosedAt(e.target.value)} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: hoje() } }} />
            <TextField label="Motivo" value={reason} required multiline minRows={3}
              onChange={e => setReason(e.target.value)} slotProps={{ htmlInput: { maxLength: 500 } }}
              placeholder="Ex.: fim da vigência sem renovação, rescisão, substituído pelo contrato 2026/12..."
              helperText={`${reason.length}/500`} />
            {error && <Alert severity="error">{error}</Alert>}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={saving}>Cancelar</Button>
          <Button type="submit" color="error" variant="contained" disabled={saving || !reason.trim() || !closedAt}>
            Encerrar contrato
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
