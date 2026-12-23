# TreinAi API

API privada de histórico de treinos e medições. Java 21, Spring Boot 3.5.7, Maven, PostgreSQL, Flyway e Spring Security. A aplicação é stateless e guarda os registros no PostgreSQL; o sistema de arquivos do contêiner não é usado para dados.

## Contrato `/api/v1`

Todos os erros usam o formato `timestamp`, `status`, `code`, `message`, `path` e `details` (lista de `{field, message}`). As páginas têm `content`, `page`, `size`, `totalElements` e `totalPages`. O tamanho padrão é 20, máximo 100. Sessões são ordenadas por `trainingDate DESC, clientId ASC`; medições por `measurementDate DESC, clientId ASC`.

| Método | Endpoint | Uso |
| --- | --- | --- |
| `POST` | `/auth/login` | Autentica a conta privada; retorna token Bearer e expiração |
| `POST` | `/auth/register` | Cria conta com código de convite; retorna token Bearer e expiração (`201`) |
| `GET` | `/auth/me` | Retorna a conta autenticada (`id`, `email`, `admin`) |
| `POST` | `/auth/logout` | Revoga a sessão do token enviado |
| `POST` | `/invites` | Somente admin: gera um código de convite de uso único (`201`, `code`, `expiresAt`) |
| `POST` | `/sessions` | Registra ou reenvia uma sessão concluída |
| `GET` | `/sessions?page=0&size=20` | Lista sessões do usuário |
| `GET` | `/sessions/{clientId}` | Consulta uma sessão própria |
| `DELETE` | `/sessions/{clientId}` | Exclui uma sessão própria |
| `POST` | `/measurements` | Registra ou reenvia uma medição |
| `GET` | `/measurements?page=0&size=20` | Lista medições do usuário |
| `GET` | `/measurements/{clientId}` | Consulta uma medição própria |
| `DELETE` | `/measurements/{clientId}` | Exclui uma medição própria |
| `GET` | `/actuator/health` | Health check público, sem detalhes internos |

`POST` retorna `201 Created` na primeira gravação, `200 OK` ao repetir exatamente o mesmo conteúdo e `409 Conflict` (`idempotency_conflict`) quando o mesmo `clientId` já existe com outro conteúdo. A chave é única por usuário e tipo de registro. O PostgreSQL aplica a unicidade e o insert concorrente é tratado atomicamente; não há sobrescrita. Exclusão de registro inexistente ou de outro usuário retorna `404`.

### Sessão

```json
{
  "clientId": "c0cf6f0d-e6cc-4ffb-929f-157ee417e067",
  "trainingDate": "2025-01-02",
  "weekNumber": 3,
  "workoutId": "A1",
  "workoutName": "Treino A1",
  "exercises": [{
    "plannedExerciseId": "press-01",
    "plannedExerciseName": "Supino",
    "executedExerciseId": "press-02",
    "executedExerciseName": "Supino com halteres",
    "muscleGroup": "peito",
    "substituted": true,
    "substitutionReason": "Equipamento ocupado",
    "rir": 2,
    "restSeconds": 90,
    "notes": null,
    "sets": [
      {"quantity": 10, "unit": "REPETITIONS", "loadKg": 25.500},
      {"quantity": 45, "unit": "SECONDS", "loadKg": null}
    ]
  }],
  "notes": null
}
```

`clientId` e `trainingDate` são obrigatórios. IDs, nomes, semana, detalhes de exercício, notas e medições opcionais ausentes podem ser `null`; listas `exercises` e `sets` devem existir, mas podem estar vazias. Quantidade é inteira e positiva; `unit` é `REPETITIONS` ou `SECONDS`. Carga é decimal em kg, não é convertida nem agrupada entre variantes.

### Medição

```json
{
  "clientId": "82ad9bcb-899a-46a1-9eb3-55df31651216",
  "measurementDate": "2025-01-02",
  "weightKg": 71.250,
  "waistCm": 82.40,
  "chestCm": null,
  "armCm": null,
  "thighCm": null,
  "sleepHours": 7.50,
  "notes": null
}
```

Somente `clientId` e `measurementDate` são obrigatórios. Valores ausentes ficam `null`, nunca são substituídos por zero. O armazenamento JSONB do PostgreSQL conserva valores decimais; limites de validação são aplicados por campo.

## Autenticação e privacidade

- Login por email/senha; não há reset de senha nem login social. A conta dona (admin) é criada pelo provisionador de ambiente (`APP_BOOTSTRAP_EMAIL` e `APP_BOOTSTRAP_PASSWORD`). Se a conta já existir, as variáveis são ignoradas e a API inicia normalmente; a conta existente nunca é alterada.
- Cadastro somente por convite: o admin chama `POST /invites` e repassa o código (formato `XXXX-XXXX-XXXX-XXXX-XXXX`, ~98 bits). Cada código vale para uma única conta e expira após `APP_INVITE_LIFETIME` (padrão `P7D`). Só o SHA-256 do código é guardado; espaços, hífens e maiúsculas/minúsculas são ignorados. `POST /auth/register` com `inviteCode`, `email` e `password` (12 a 72 bytes) retorna `400 invalid_invite` para código inválido, expirado ou usado, `400 invalid_password_length` e `409 email_already_registered`. Tentativas rejeitadas não consomem o convite, mas após 5 conflitos de email o convite deixa de valer (limita a descoberta de emails cadastrados). Contas cadastradas não são admin.
- Senhas de 12 a 72 bytes UTF-8 são armazenadas com BCrypt (fator 12). Após cinco falhas para o mesmo email normalizado, novos logins ficam bloqueados por 15 minutos. A chave é guardada como SHA-256, não como email em texto claro.
- O login emite um token aleatório opaco com validade fixa de 12 horas. Só o SHA-256 do token é persistido. O cliente envia `Authorization: Bearer ...`; logout revoga o token. Respostas, corpos, tokens e credenciais não são escritos nos logs.
- Para o Angular, mantenha o token somente em memória e faça login novamente após recarregar a página. Não o persista em `localStorage` ou `sessionStorage`; proteja a aplicação contra XSS e mantenha HTTPS. A API não usa cookies, então não requer CSRF nem CORS com credenciais.
- Configure `APP_CORS_ALLOWED_ORIGINS` com origens completas e explícitas, separadas por vírgula (por exemplo `https://treinaai.github.io` e `http://localhost:4200`). Não inclua caminhos e nunca use `*`. O padrão local é somente `http://localhost:4200`.
- As consultas e exclusões sempre incluem o usuário autenticado. O health check público revela apenas status geral; outros endpoints Actuator não são expostos.

## Execução local

Pré-requisitos: JDK 21, Maven 3.9+ e Docker Compose.

```sh
# PostgreSQL e API (a primeira inicialização cria a conta admin)
APP_BOOTSTRAP_EMAIL=owner@example.test \
APP_BOOTSTRAP_PASSWORD=dev-only-change-this-password \
docker compose up --build -d

curl -i http://localhost:8080/actuator/health
```

Os valores do Compose (`treinai`, `local-only-password` e a senha acima) são somente exemplos locais. Não os reutilize em ambientes compartilhados. O banco local persiste no volume `postgres_data`; Flyway é a única ferramenta de alteração de esquema, e Hibernate usa `ddl-auto=validate`.

Para executar os testes de integração, Docker precisa estar ativo. Os testes iniciam PostgreSQL 17 com Testcontainers:

```sh
mvn test
```

## Chamadas de exemplo

```sh
BASE=http://localhost:8080/api/v1
TOKEN=$(curl -fsS "$BASE/auth/login" \
  -H 'Content-Type: application/json' \
  -d '{"email":"owner@example.test","password":"dev-only-change-this-password"}' |
  python3 -c 'import json,sys; print(json.load(sys.stdin)["accessToken"])')

curl -i "$BASE/sessions" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d @session.json
curl -s "$BASE/sessions?page=0&size=20" -H "Authorization: Bearer $TOKEN"
curl -i "$BASE/measurements" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d @measurement.json
curl -i -X DELETE "$BASE/sessions/CLIENT_UUID" -H "Authorization: Bearer $TOKEN"
# Somente admin: gera um convite de uso único para outra pessoa
curl -s -X POST "$BASE/invites" -H "Authorization: Bearer $TOKEN"
curl -i -X POST "$BASE/auth/logout" -H "Authorization: Bearer $TOKEN"
```

Substitua `CLIENT_UUID` e os exemplos locais antes de usar. Nunca registre o valor de `TOKEN` em logs ou scripts persistentes.

## Integração offline e importação futura

O frontend continua sendo a autoridade para catálogo, progressão, próximo treino, rascunhos e timer. Para sincronização futura, gere o UUID do cliente uma vez ao concluir o treino ou medição, persista o registro e UUID numa fila local, envie quando houver rede e remova da fila somente após `201` ou `200`. Um `409` precisa ser apresentado para tratamento explícito; este MVP não atualiza registros, faz merge, sincronização bidirecional ou resolução automática de conflitos. Exclusão é explícita.

Para importar o histórico antigo, gere UUID v5 (RFC 4122), usando o namespace DNS padrão `6ba7b810-9dad-11d1-80b4-00c04fd430c8` e os bytes UTF-8 da chave `treinai:legacy:v1:<user-key>:session:<legacy-record-key>` ou `...:measurement:<legacy-record-key>`. `user-key` deve ser o UUID estável da conta e `legacy-record-key` uma chave de origem estável. Reutilize a mesma chave em cada tentativa. Se o registro antigo não tiver ID, atribua e persista uma chave de origem estável antes da importação; não use somente data/nome (colidem). Preserve literalmente nomes/IDs originais quando existirem, envie `null` para dados ausentes e `[]` para listas ausentes. Não associe exercícios A/B ao futuro ABC por semelhança. IDs de exercício só devem ser enviados quando conhecidos; os nomes planejado e executado são snapshots independentes do catálogo.

Ainda falta um adaptador no Angular para DTOs, login e bearer token em memória, fila offline, política de conflito `409`, UUIDs estáveis e testes de contrato. Nenhum dado foi migrado nesta entrega.

## Render: configuração e cuidados

1. Crie manualmente um **Web Service** com runtime **Docker** apontando para este repositório, região próxima ao banco, health check `/actuator/health` e `PORT` fornecida pelo Render. O Dockerfile usa Java 21, executa como usuário sem root e não grava dados no disco do serviço.
2. Crie PostgreSQL gerenciado e configure a conexão interna do serviço com `PGHOST`, `PGPORT`, `PGDATABASE`, `PGUSER` e `PGPASSWORD` nos campos privados/secretos do Render. A URL JDBC é formada pelo Spring. Não publique a porta do banco nem use URL externa do banco entre serviços Render.
3. Configure `APP_CORS_ALLOWED_ORIGINS` para a origem real do site Angular. Configure os dois valores `APP_BOOTSTRAP_*` (como secretos) para criar a conta admin. Mantê-los depois não impede reinícios, mas remover reduz a exposição da senha.
4. Antes de tratar como produção, selecione um plano PostgreSQL pago adequado, confirme backups e retenção incluídos, teste restauração e registre responsáveis. Não use serviço gratuito/de teste para histórico real.
5. Para rollback, reverta o deploy do Web Service para a imagem/revisão anterior. Migrações Flyway são aditivas e não devem ser revertidas automaticamente; faça backup/snapshot antes de mudanças de esquema e prefira uma nova migração corretiva. Só restaure banco com avaliação do impacto em gravações posteriores.

**Custos e limites:** a documentação oficial do Render não pôde ser consultada no ambiente desta implementação (falha de resolução de DNS); portanto, este README não afirma preços, duração de suspensão, retenção ou disponibilidade de backups atuais. Antes de provisionar, confirme os valores e limites vigentes diretamente em [preços](https://render.com/pricing), [PostgreSQL](https://render.com/docs/postgresql), [serviços gratuitos](https://render.com/docs/free) e [backups](https://render.com/docs/postgresql-backups). Serviço gratuito pode suspender por inatividade e banco gratuito pode ter retenção/backup diferentes dos planos pagos: considere sempre ambiente de teste até confirmar os termos atuais. Não há provisionamento ou deploy efetuado.
