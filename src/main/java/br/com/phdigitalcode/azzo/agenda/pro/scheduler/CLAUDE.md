# scheduler/ — tarefas agendadas

Contexto geral da API: `CLAUDE.md` na raiz do `api_agenda`. Aqui, só esta pasta.

## O que é

~29 tarefas `@Scheduled` que mantêm o sistema andando sem ação do usuário. O scheduler só **dispara**; a regra fica em
`service/` (muitos `*Service`/`*Worker`).

## Convenções

- **`fixedDelay` com atraso inicial** (ex.: `PT5M` e `initialDelay PT30S`), de propósito: equivale ao `concurrentExecution = SKIP`
  do Quarkus original, ou seja, a próxima execução só é marcada **depois** que a anterior termina. Não troque por `fixedRate`
  nem por `cron` sem pensar em sobreposição.
- **Toda tarefa tem trava entre cópias da API (ShedLock, tabela `shedlock`, V191).** Duas cópias no ar (troca blue-green) não rodam
  a mesma tarefa ao mesmo tempo: sem a trava, lembrete, cobrança e NFS-e saíam em dobro. Regras (o `TravaDasTarefasAgendadasTest`
  reprova o build se uma for quebrada):
  - todo `@Scheduled` leva `@SchedulerLock(name, lockAtMostFor, lockAtLeastFor)`, com `name` único (máx. 64 caracteres);
  - o método **precisa ser `public` e não `final`** (o ShedLock só intercepta assim; em método package-private a anotação é
    ignorada em silêncio) e a classe não pode ser `final`;
  - `lockAtMostFor` bem acima da duração esperada (é a rede de segurança se a cópia morrer no meio: a trava só expira depois dele);
    `lockAtLeastFor` evita que a outra cópia repita a tarefa logo depois (nas diárias, `PT5M`; nas periódicas, cerca de metade do intervalo);
  - **tarefa que despacha trabalho assíncrono** não pode usar `@SchedulerLock` (a trava soltaria no retorno do método, com o
    trabalho ainda rodando). Foi o caso do `EmailJobScheduler`: `findNextNewBatch` não reserva os jobs, então duas cópias enviariam o
    mesmo e-mail. Ele toma a trava na mão (`LockProvider`) e só a solta no `onComplete`. Entra na lista `SEM_TRAVA_DE_PROPOSITO` do teste, com o motivo;
  - tarefa que cuida de estado **em memória desta cópia** (o `heartbeat` do SSE do chat) tem de rodar em todas: também fica na lista.
  Algumas consultas já usam `SKIP LOCKED` (`AgendamentoRepository`, `AuditEventRepository`) e `SeladorDaAuditoria`/`ServicoAgendamentos`
  também têm trava própria; a trava do ShedLock é a camada de fora, por tarefa.
- **Uma thread só para todas as tarefas.** Nenhum `application*.yml` configura `spring.task.scheduling`, então vale o padrão
  do Spring Boot (pool de 1 thread, não verificado em runtime): as ~29 tarefas rodam **em fila**, e uma lenta atrasa as demais
  (a atualização das views de relatório leva 1–5 s). Tarefa nova não pode ser um loop longo nem fazer chamada externa sem
  timeout. Se algum dia as tarefas atrasarem, o primeiro ajuste é `spring.task.scheduling.pool.size`.
  (O envio de e-mail e a importação têm executores próprios, configurados em `application.yml`.)
- Toda tarefa precisa ser **idempotente** e tolerar falha no meio: ela roda de novo no próximo ciclo.

## Tarefas por assunto

| Assunto | Tarefas |
|---|---|
| Agenda | `ReminderScheduler` (dois disparos), `AppointmentNoShowScheduler`, `AppointmentDepositExpirationScheduler`, `CheckoutIntentExpirationScheduler` |
| Mensageria | `WhatsAppBookingReactivationScheduler`, `WhatsAppTemplateStatusScheduler`, `ChatMessageRetentionScheduler`, `EmailJobScheduler` |
| Fiscal | `FiscalDanfeJobScheduler`, `NfsePdfJobScheduler`, `NfseStatusPollingScheduler`, `NfseOperationalAlertScheduler` |
| Cobrança e assinatura | `ConsultaDeCobrancasScheduler`, `ConsultaDeAssinaturasNoCartaoScheduler`, `ClientMembershipCancellationScheduler`, `LicenseExpirationNotificationScheduler`, `VendasTefSemRespostaScheduler`, `LiberacaoDeDocumentoDeTrialScheduler` |
| Fidelidade e vales | `ExpiracaoDePontosScheduler`, `ExpiracaoDeValesScheduler`, `RecurringTransactionScheduler` |
| Importação | `ProcessadorImportacaoClientesScheduler`, `ProcessadorImportacaoEstoqueScheduler` |
| LGPD e auditoria | `LgpdRetentionScheduler`, `AuditRetentionPurgeScheduler`, `SeladorDaAuditoriaScheduler`, `ConferenciaDaAuditoriaScheduler` |
| Relatórios | `ReportMaterializedViewRefreshScheduler` (atualiza as views por uma função criada na V165) |

## Cuidados

- Tarefa nova: ponha `@SchedulerLock` (método `public`), registre aqui, dê um atraso inicial diferente das vizinhas (para não subirem todas juntas) e escreva teste
  em `src/test/.../scheduler/`.
- Tarefa que envia algo ao cliente (WhatsApp, e-mail) deve registrar o envio **antes de repetir** para não mandar duas vezes.
- Mudou o intervalo? Procure se outro processo depende dele (ex.: polling de NFS-e e alerta operacional).
