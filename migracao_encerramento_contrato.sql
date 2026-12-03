-- ENC-10: encerramento de contrato. Rodar no MySQL do servidor DEPOIS de subir o backend novo
-- (o Hibernate cria closed_at e closing_reason, mas não acrescenta valores novos às colunas ENUM do histórico).
-- Sem isto, encerrar ou reabrir dá erro 500 ("Data truncated for column 'new_status'").
-- Pode rodar mais de uma vez: só redefine as listas de valores, nenhum dado é apagado.

ALTER TABLE contracts
    MODIFY COLUMN status ENUM('AGUARDANDO_EMAIL_INTERESSE','EMAIL_ENVIADO','EM_VIGENCIA','ENCERRADO','RENOVACAO_ABERTA_SEI') NOT NULL;

ALTER TABLE contract_status_history
    MODIFY COLUMN previous_status ENUM('AGUARDANDO_EMAIL_INTERESSE','EMAIL_ENVIADO','EM_VIGENCIA','ENCERRADO','RENOVACAO_ABERTA_SEI') NOT NULL,
    MODIFY COLUMN new_status ENUM('AGUARDANDO_EMAIL_INTERESSE','EMAIL_ENVIADO','EM_VIGENCIA','ENCERRADO','RENOVACAO_ABERTA_SEI') NOT NULL,
    MODIFY COLUMN status_trigger ENUM('ADITIVO_REGISTRADO','CONTRACT_CLOSED','CONTRACT_EDITED','CONTRACT_REOPENED','DEADLINE','INTEREST_EMAIL_GENERATED','TECHNICAL_OPINION_GENERATED') NOT NULL;

-- Conferência (só leitura): as quatro colunas devem listar ENCERRADO / CONTRACT_CLOSED / CONTRACT_REOPENED.
SELECT table_name, column_name, column_type
FROM information_schema.columns
WHERE table_schema = DATABASE()
  AND table_name IN ('contracts', 'contract_status_history')
  AND data_type = 'enum';
