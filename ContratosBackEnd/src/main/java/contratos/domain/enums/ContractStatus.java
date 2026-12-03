package contratos.domain.enums;

public enum ContractStatus {
    EM_VIGENCIA,
    AGUARDANDO_EMAIL_INTERESSE,
    EMAIL_ENVIADO,
    RENOVACAO_ABERTA_SEI,
    /** Encerrado por Admin/Controle Interno (fim sem renovação, rescisão...). Sai do ciclo; só o Admin reabre. */
    ENCERRADO
}
