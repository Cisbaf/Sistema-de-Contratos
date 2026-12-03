# Controle de Contratos CISBAF

O projeto está sendo evoluído para uma arquitetura separada:

- `ContratosBackEnd/`: Java 21, Spring Boot, Spring Security, JWT, JPA/MySQL, Lombok e Springdoc OpenAPI;
- `ContratosFrontEnd/`: Next.js App Router, TypeScript e Material UI (MUI);
- `src/`: código Django anterior, mantido temporariamente como referência para migração de dados.

A referência funcional oficial é `especificacao_sistema_cisbaf.md`. O planejamento técnico está em `PLANO_EVOLUCAO_CISBAF.md`, e o estado atual do projeto (módulos concluídos, decisões e próximo passo) em `CONTEXTO_IA.md`. Situação em 25/09/2026: módulos de contratos, renovação/documentos, anexos e financeiro (com o ateste dos fiscais) concluídos; próximo módulo: notificações automáticas. Esses documentos de planejamento não são versionados neste repositório.

## Ciclo de vida do contrato

```
EM_VIGENCIA ──(faltam 6 meses)──▶ AGUARDANDO_EMAIL_INTERESSE
     ▲                                     │ todos os fiscais confirmam o e-mail
     │                                     ▼
     │                               EMAIL_ENVIADO
     │                                     │ todos os fiscais enviam a opinião
     │                                     ▼
     └──(Termo Aditivo registrado)── RENOVACAO_ABERTA_SEI
```

| Passagem | Quem faz | Como | Gatilho no histórico |
|---|---|---|---|
| Em vigência → Aguardando e-mail de interesse | Sistema | `ContractStatusService` roda ao subir o backend e todo dia às 01:00; pega quem termina em até 6 meses. Contrato já vencido é ignorado. | `DEADLINE` |
| Aguardando e-mail → E-mail enviado | Fiscais do contrato | Cada fiscal confirma o envio (`POST /api/contracts/{id}/interest-email/confirm`). Na confirmação do último, o documento final é gerado e o status avança. | `INTEREST_EMAIL_GENERATED` |
| E-mail enviado → Renovação aberta no SEI | Fiscais do contrato | Cada fiscal envia a sua opinião (`POST /api/contracts/{id}/technical-opinion/submit`). No envio do último, o parecer técnico é gerado e o status avança. | `TECHNICAL_OPINION_GENERATED` |
| Renovação aberta no SEI → Em vigência | Admin ou Controle Interno | Registra o Termo Aditivo com documento e nova data de término (`POST /api/contracts/{id}/amendments`). Respeita o limite de prorrogação, se houver; o campo `ta` sobe um número e confirmações e pareceres do ciclo são zerados. | `ADITIVO_REGISTRADO` |

Fora do ciclo:

- **Editar a data de término** recalcula o status (`CONTRACT_EDITED`): volta para Em vigência se o fim ficar a mais de 6 meses; se a renovação já tinha começado, ela é cancelada e o status é recalculado. Com a renovação em andamento, só o Admin altera as datas.
- **Alertas por e-mail** (`NotificationJob`, todo dia às 08:00) com 6 e 4 meses de antecedência, independentes do status; quem já está dentro dos 4 meses recebe só o de 4. Os prazos ficam em Parâmetros e o envio real depende de `NOTIFICATIONS_MAIL_ENABLED`.
- **Encerrar / reabrir** (`POST /api/contracts/{id}/close` com data e motivo, Admin ou Controle Interno; `POST /api/contracts/{id}/reopen`, só Admin): status `ENCERRADO`, gatilhos `CONTRACT_CLOSED` / `CONTRACT_REOPENED`. Encerrado não edita, não renova e não recebe alertas, mas aceita lançamentos. No deploy, rodar `migracao_encerramento_contrato.sql` (ENUMs do histórico).
- **Vencido** não é um status do banco: a tela mostra em vermelho o contrato cuja data de fim passou sem aditivo registrado.
- **Linha do tempo** (`GET /api/contracts/{id}/timeline`): reúne mudanças de status, documentos, anexos e lançamentos.

## Executar com Docker

```bash
cp .env.example .env
docker compose up --build
```

Abra `http://localhost:3000`. As credenciais iniciais padrão são `admin@cisbaf.org.br` / `admin123`; altere-as no `.env` antes de usar em produção.

## Endpoints

O backend segue o mesmo tratamento do projeto Troca de Plantão: todos os endpoints ficam sob `/api`, usam respostas HTTP REST e autenticação stateless com JWT no cookie HTTP-only `auth_token` ou no header `Authorization: Bearer`.

- `POST /api/auth/login`, `POST /api/auth/logout`, `GET /api/auth/validate`;
- `GET|POST /api/contracts`, `GET|PUT|DELETE /api/contracts/{id}`, `GET /api/contracts/mine`;
- renovação: `/api/contracts/{id}/interest-email/*`, `/api/contracts/{id}/technical-opinion/*`, `GET /api/contracts/{id}/supplier-mask/preview`;
- templates e documentos: `/api/document-templates`, `/api/generate-document` (`/history`, `/download`);
- anexos do contrato: `/api/attachment/*`;
- financeiro: `/api/contracts/{id}/lancamentos` (`/saldo`, `/historico`), `PUT|DELETE /api/lancamentos/{id}`, `/api/lancamentos/{id}/checklist` (`/preview`);
- `GET|POST /api/users`, `PUT|DELETE /api/users/{id}`, `GET /api/users/me`;
- `GET|POST /api/sectors`, `PUT|DELETE /api/sectors/{id}`.

O frontend utiliza rotas BFF em `/api/[...path]`: o JWT não fica disponível ao JavaScript do navegador e é encaminhado internamente ao Spring como Bearer token.

## OpenAPI e Swagger

O backend possui Springdoc OpenAPI. Rotas padrão:

- especificação JSON: `http://localhost:8080/v3/api-docs`;
- Swagger UI: `http://localhost:8080/swagger-ui/index.html`.

Essas rotas ainda devem ser alinhadas à cadeia do Spring Security. Até essa decisão, podem exigir autenticação. A exposição em produção também precisa ser definida.

## Desenvolvimento sem Docker

Backend (requer MySQL):

```bash
cd ContratosBackEnd
mvn spring-boot:run
```

Frontend (requer Node.js 22):

```bash
cd ContratosFrontEnd
npm install
npm run dev
```

Defina `BACKEND_INTERNAL_URL=http://localhost:8080/api` no ambiente do frontend.
