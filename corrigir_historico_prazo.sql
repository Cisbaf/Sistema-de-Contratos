-- Limpa o histórico de status deixado pelo defeito da atualização por prazo na subida do backend (corrigido em 02/12/2026).
-- Sintoma: a cada reinício entrava uma linha "Por prazo: Em vigência -> Aguardando e-mail de interesse" no histórico,
-- mas o contrato continuava "Em vigência".
-- Rodar no MySQL do servidor DEPOIS de subir o backend corrigido (ele já grava o status certo ao subir).
-- Também funciona se rodar antes. Pode rodar mais de uma vez. Não mexe em contratos, só em linhas repetidas do histórico.

-- Antes: quantas linhas "por prazo" cada contrato tem (mais de 1 na mesma transição = repetida).
SELECT c.number_contract, c.status, COUNT(*) AS linhas_por_prazo
FROM contract_status_history h
JOIN contracts c ON c.id = h.contract_id
WHERE h.status_trigger = 'DEADLINE'
GROUP BY c.id, c.number_contract, c.status
ORDER BY linhas_por_prazo DESC, c.number_contract;

START TRANSACTION;

-- 1) Linhas "por prazo" de contratos que ainda estão "Em vigência": a mudança nunca foi gravada no contrato.
--    (Se o backend corrigido já subiu, estes contratos não estão mais "Em vigência" e nada é apagado aqui.)
DELETE h
FROM contract_status_history h
JOIN contracts c ON c.id = h.contract_id
WHERE h.status_trigger = 'DEADLINE'
  AND h.previous_status = 'EM_VIGENCIA'
  AND h.new_status = 'AGUARDANDO_EMAIL_INTERESSE'
  AND c.status = 'EM_VIGENCIA';

-- 2) Repetidas: a mesma transição "por prazo" no mesmo contrato, sem nenhuma outra mudança entre elas.
--    Fica só a mais recente (a que de fato mudou o contrato). Ciclos diferentes (com aditivo no meio) ficam.
DELETE h
FROM contract_status_history h
JOIN (SELECT id, contract_id, previous_status, new_status, status_trigger FROM contract_status_history) mais_nova
  ON mais_nova.contract_id = h.contract_id
 AND mais_nova.id > h.id
 AND mais_nova.status_trigger = 'DEADLINE'
 AND mais_nova.previous_status = h.previous_status
 AND mais_nova.new_status = h.new_status
WHERE h.status_trigger = 'DEADLINE'
  AND NOT EXISTS (
      SELECT 1
      FROM (SELECT id, contract_id, status_trigger FROM contract_status_history) entre
      WHERE entre.contract_id = h.contract_id
        AND entre.id > h.id
        AND entre.id < mais_nova.id
        AND entre.status_trigger <> 'DEADLINE'
  );

COMMIT;

-- Depois: cada contrato deve ter no máximo 1 linha "por prazo" por ciclo, e quem tem a linha não está "Em vigência".
SELECT c.number_contract, c.status, COUNT(*) AS linhas_por_prazo
FROM contract_status_history h
JOIN contracts c ON c.id = h.contract_id
WHERE h.status_trigger = 'DEADLINE'
GROUP BY c.id, c.number_contract, c.status
ORDER BY linhas_por_prazo DESC, c.number_contract;
