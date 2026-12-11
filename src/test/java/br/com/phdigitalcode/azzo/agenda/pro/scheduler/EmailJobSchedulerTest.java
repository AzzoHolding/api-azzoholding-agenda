package br.com.phdigitalcode.azzo.agenda.pro.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import br.com.phdigitalcode.azzo.agenda.pro.integration.EmailJobService;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;

/**
 * Cobre {@code EmailJobScheduler} (espelha {@code modules/email/infrastructure/scheduler/EmailJobScheduler.java}).
 *
 * <p>O ponto central e o guard manual ({@code AtomicBoolean}): como {@code processPendingJobsAsync}
 * despacha trabalho assincrono e retorna na hora, uma segunda chamada enquanto a rodada anterior
 * ainda "esta em execucao" (onComplete nao disparou) deve ser ignorada.
 *
 * <p>Tambem cobre a trava entre copias da API: so quem a obtem processa, e ela so e solta quando a rodada
 * assincrona termina (senao a outra copia leria os mesmos jobs e o e-mail sairia em dobro).
 */
@ExtendWith(MockitoExtension.class)
class EmailJobSchedulerTest {

  @Mock private EmailJobService emailJobService;
  @Mock private LockProvider lockProvider;
  @Mock private SimpleLock trava;

  private EmailJobScheduler scheduler;

  @org.junit.jupiter.api.BeforeEach
  void setUp() {
    // Por padrao esta copia consegue a trava; os testes de "outra copia" refazem o stub.
    org.mockito.Mockito.lenient().when(lockProvider.lock(any())).thenReturn(Optional.of(trava));
    scheduler = new EmailJobScheduler(emailJobService, lockProvider);
  }

  @Test
  void processarFilaChamaServicoQuandoNaoHaRodadaEmExecucao() {
    when(emailJobService.processPendingJobsAsync(any())).thenReturn(0);

    scheduler.processarFila();

    verify(emailJobService, times(1)).processPendingJobsAsync(any());
  }

  @Test
  void processarFilaIgnoraSegundaChamadaEnquantoRodadaAnteriorNaoCompletou() {
    // onComplete nunca invocado aqui -> simula processamento assincrono ainda em andamento.
    when(emailJobService.processPendingJobsAsync(any())).thenReturn(5);

    scheduler.processarFila();
    scheduler.processarFila();

    verify(emailJobService, times(1)).processPendingJobsAsync(any());
  }

  @Test
  void processarFilaPermiteNovaRodadaAposOnCompleteDaAnterior() {
    ArgumentCaptor<Runnable> onCompleteCaptor = ArgumentCaptor.forClass(Runnable.class);
    when(emailJobService.processPendingJobsAsync(onCompleteCaptor.capture())).thenReturn(3);

    scheduler.processarFila();
    onCompleteCaptor.getValue().run();
    scheduler.processarFila();

    verify(emailJobService, times(2)).processPendingJobsAsync(any());
  }

  @Test
  void processarFilaLiberaGuardImediatamenteQuandoNaoHaJobsProcessados() {
    when(emailJobService.processPendingJobsAsync(any())).thenReturn(0);

    scheduler.processarFila();
    scheduler.processarFila();

    verify(emailJobService, times(2)).processPendingJobsAsync(any());
  }

  @Test
  void processarFilaLiberaGuardQuandoServicoLancaExcecao() {
    when(emailJobService.processPendingJobsAsync(any())).thenThrow(new RuntimeException("falha"));

    try {
      scheduler.processarFila();
    } catch (RuntimeException ignored) {
      // esperado: excecao repropagada
    }
    // doReturn (nao when/thenReturn): o stub anterior lanca excecao, e when(mock.foo()) chamaria
    // foo() de verdade para registrar o novo stub, disparando a excecao antes de reconfigurar.
    org.mockito.Mockito.doReturn(0).when(emailJobService).processPendingJobsAsync(any());
    scheduler.processarFila();

    verify(emailJobService, times(2)).processPendingJobsAsync(any());
  }

  @Test
  void processarFilaNaoProcessaQuandoOutraCopiaDaApiTemATrava() {
    when(lockProvider.lock(any())).thenReturn(Optional.empty());

    scheduler.processarFila();

    verify(emailJobService, never()).processPendingJobsAsync(any());
  }

  @Test
  void processarFilaPedeATravaComONomeEOPrazoCertos() {
    when(emailJobService.processPendingJobsAsync(any())).thenReturn(0);
    ArgumentCaptor<LockConfiguration> pedido = ArgumentCaptor.forClass(LockConfiguration.class);

    scheduler.processarFila();

    verify(lockProvider).lock(pedido.capture());
    assertThat(pedido.getValue().getName()).isEqualTo(EmailJobScheduler.NOME_DA_TRAVA);
    assertThat(pedido.getValue().getLockAtMostFor()).isEqualTo(EmailJobScheduler.TRAVA_MAXIMA);
  }

  @Test
  void processarFilaSoltaATravaSoQuandoARodadaAssincronaTermina() {
    ArgumentCaptor<Runnable> onCompleteCaptor = ArgumentCaptor.forClass(Runnable.class);
    when(emailJobService.processPendingJobsAsync(onCompleteCaptor.capture())).thenReturn(4);

    scheduler.processarFila();
    verify(trava, never()).unlock();

    onCompleteCaptor.getValue().run();
    verify(trava, times(1)).unlock();
  }

  @Test
  void processarFilaSoltaATravaNaHoraQuandoNaoHaJobs() {
    when(emailJobService.processPendingJobsAsync(any())).thenReturn(0);

    scheduler.processarFila();

    verify(trava, times(1)).unlock();
  }

  @Test
  void processarFilaSoltaATravaQuandoOServicoLancaExcecao() {
    when(emailJobService.processPendingJobsAsync(any())).thenThrow(new RuntimeException("falha"));

    try {
      scheduler.processarFila();
    } catch (RuntimeException ignored) {
      // esperado
    }

    verify(trava, times(1)).unlock();
  }

  @Test
  void onCompleteChamadoDuasVezesSoltaATravaUmaVez() {
    ArgumentCaptor<Runnable> onCompleteCaptor = ArgumentCaptor.forClass(Runnable.class);
    when(emailJobService.processPendingJobsAsync(onCompleteCaptor.capture())).thenReturn(2);

    scheduler.processarFila();
    onCompleteCaptor.getValue().run();
    onCompleteCaptor.getValue().run();

    verify(trava, times(1)).unlock();
  }
}
