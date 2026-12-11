package br.com.phdigitalcode.azzo.agenda.pro.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.scheduling.annotation.Scheduled;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * Toda tarefa {@code @Scheduled} precisa de trava entre copias da API ({@code @SchedulerLock}), senao, com duas
 * copias no ar (troca blue-green), ela roda em dobro: lembrete, cobranca ou NFS-e duplicados. Este teste varre o
 * codigo e reprova o build se uma tarefa nova entrar sem trava, ou se a trava nao puder funcionar.
 *
 * <p>O ShedLock so intercepta metodo <b>publico e nao final</b> de classe nao final; do contrario o
 * {@code @SchedulerLock} e ignorado em silencio e a tarefa fica sem trava sem que ninguem perceba.
 */
class TravaDasTarefasAgendadasTest {

  private static final String PACOTE = "br.com.phdigitalcode.azzo.agenda.pro";

  /**
   * Tarefas que de proposito NAO usam {@code @SchedulerLock}. Cada uma precisa de motivo.
   * <ul>
   *   <li>{@code ChatRealtimePublisher.heartbeat}: mantem vivas as conexoes SSE que estao na memoria DESTA copia;
   *       tem de rodar em todas.</li>
   *   <li>{@code EmailJobScheduler.processarFila}: trava manual ({@code LockProvider}), solta so quando o envio
   *       assincrono termina; ver {@code EmailJobSchedulerTest}.</li>
   * </ul>
   */
  private static final Set<String> SEM_TRAVA_DE_PROPOSITO =
      Set.of("ChatRealtimePublisher.heartbeat", "EmailJobScheduler.processarFila");

  @Test
  void todaTarefaAgendadaTemTravaEntreCopiasQueFunciona() throws Exception {
    List<String> problemas = new ArrayList<>();
    Set<String> nomesDeTrava = new HashSet<>();
    int tarefas = 0;

    for (Class<?> classe : classesDoProjeto()) {
      for (Method metodo : classe.getDeclaredMethods()) {
        if (metodo.getAnnotationsByType(Scheduled.class).length == 0) continue;
        tarefas++;
        String id = classe.getSimpleName() + "." + metodo.getName();
        if (SEM_TRAVA_DE_PROPOSITO.contains(id)) continue;

        SchedulerLock trava = metodo.getAnnotation(SchedulerLock.class);
        if (trava == null) {
          problemas.add(id + ": @Scheduled sem @SchedulerLock");
          continue;
        }
        if (!Modifier.isPublic(metodo.getModifiers()) || Modifier.isFinal(metodo.getModifiers())) {
          problemas.add(id + ": o metodo precisa ser public e nao final (senao o ShedLock nao o intercepta)");
        }
        if (Modifier.isFinal(classe.getModifiers())) {
          problemas.add(id + ": a classe nao pode ser final (o ShedLock a proxia)");
        }
        if (trava.name().isBlank() || trava.name().length() > 64) {
          problemas.add(id + ": name da trava vazio ou maior que 64 (coluna shedlock.name)");
        }
        if (!nomesDeTrava.add(trava.name())) {
          problemas.add(id + ": name da trava repetido: " + trava.name());
        }
        if (trava.lockAtMostFor().isBlank()) {
          problemas.add(id + ": lockAtMostFor vazio (trava presa se a copia morrer no meio)");
        }
      }
    }

    // Sanidade: se a varredura nao achou as tarefas, o teste acima passaria vazio.
    assertThat(tarefas).as("tarefas @Scheduled encontradas").isGreaterThan(25);
    assertThat(problemas).as("tarefas agendadas sem trava valida").isEmpty();
  }

  private static List<Class<?>> classesDoProjeto() throws ClassNotFoundException {
    ClassPathScanningCandidateComponentProvider varredura =
        new ClassPathScanningCandidateComponentProvider(false);
    varredura.addIncludeFilter((leitor, fabrica) -> true);
    List<Class<?>> classes = new ArrayList<>();
    for (BeanDefinition definicao : varredura.findCandidateComponents(PACOTE)) {
      classes.add(
          Class.forName(
              definicao.getBeanClassName(), false, TravaDasTarefasAgendadasTest.class.getClassLoader()));
    }
    return classes;
  }
}
