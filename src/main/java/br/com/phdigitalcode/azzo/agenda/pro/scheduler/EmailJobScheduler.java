package br.com.phdigitalcode.azzo.agenda.pro.scheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import br.com.phdigitalcode.azzo.agenda.pro.integration.EmailJobService;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;

/**
 * Espelha {@code modules/email/infrastructure/scheduler/EmailJobScheduler.java}.
 *
 * <p>{@code fixedRateString} reproduz o {@code @Scheduled(every = "3m")} do original (periodo
 * fixo entre inicios de execucao, nao entre o fim de uma e o inicio da proxima). O {@link
 * AtomicBoolean} de guarda e preservado tal como no original: diferente de
 * {@code NfsePdfJobScheduler}/{@code FiscalDanfeJobScheduler} (que processam tudo de forma
 * sincrona dentro do metodo agendado), aqui {@code processPendingJobsAsync} despacha o trabalho
 * para um executor em background e retorna quase imediatamente — o {@code ConcurrentExecution.SKIP}
 * do Quarkus (e o equivalente implicito do {@code @Scheduled} do Spring, que so reagenda apos o
 * metodo retornar) protegeria apenas a chamada do metodo em si, nao o processamento assincrono que
 * ele disparou. Por isso o guard manual continua sendo a unica protecao real contra rodadas
 * sobrepostas.
 *
 * <p><b>Trava entre copias da API (ShedLock, manual).</b> O guard acima e por processo: com duas copias da API
 * (troca blue-green), cada uma leria os mesmos jobs {@code NEW} ({@code findNextNewBatch} nao reserva nada) e o
 * mesmo e-mail sairia duas vezes. Um {@code @SchedulerLock} comum nao serve: ele solta a trava quando o metodo
 * retorna, e o envio ainda esta rodando no executor. Por isso a trava e tomada aqui e so e solta no
 * {@code onComplete} da rodada (ou na hora, se nao houve job), com {@link #TRAVA_MAXIMA} como rede de seguranca
 * caso a copia morra no meio do lote.
 */
@Component
public class EmailJobScheduler {

  private static final Logger LOG = LoggerFactory.getLogger(EmailJobScheduler.class);

  static final String NOME_DA_TRAVA = "EmailJob.processarFila";
  static final Duration TRAVA_MAXIMA = Duration.ofMinutes(15);

  private final EmailJobService emailJobService;
  private final LockProvider lockProvider;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private final AtomicReference<SimpleLock> travaDaRodada = new AtomicReference<>();

  public EmailJobScheduler(EmailJobService emailJobService, LockProvider lockProvider) {
    this.emailJobService = emailJobService;
    this.lockProvider = lockProvider;
  }

  @Scheduled(fixedRateString = "${app.email.jobs.scheduler.every:PT3M}")
  void processarFila() {
    if (!running.compareAndSet(false, true)) {
      LOG.info("Email job scheduler ignorado porque ainda existe rodada em execucao.");
      return;
    }

    try {
      Optional<SimpleLock> trava =
          lockProvider.lock(
              new LockConfiguration(Instant.now(), NOME_DA_TRAVA, TRAVA_MAXIMA, Duration.ZERO));
      if (trava.isEmpty()) {
        LOG.debug("Email job scheduler: outra copia da API esta processando a fila.");
        running.set(false);
        return;
      }
      travaDaRodada.set(trava.get());

      int processed = emailJobService.processPendingJobsAsync(this::encerrarRodada);
      if (processed > 0) {
        LOG.info("email_job_scheduler processed={}", processed);
      } else {
        encerrarRodada();
      }
    } catch (RuntimeException e) {
      encerrarRodada();
      throw e;
    }
  }

  /** Solta a trava entre copias e o guard desta copia. Seguro de chamar mais de uma vez. */
  private void encerrarRodada() {
    SimpleLock trava = travaDaRodada.getAndSet(null);
    try {
      if (trava != null) {
        trava.unlock();
      }
    } catch (RuntimeException e) {
      LOG.warn("Email job scheduler: falha ao soltar a trava (expira sozinha em ate {}).", TRAVA_MAXIMA, e);
    } finally {
      running.set(false);
    }
  }
}
