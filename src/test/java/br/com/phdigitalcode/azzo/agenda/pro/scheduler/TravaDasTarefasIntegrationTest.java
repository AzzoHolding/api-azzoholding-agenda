package br.com.phdigitalcode.azzo.agenda.pro.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;

/**
 * A trava entre copias da API contra um PostgreSQL real: a V191 cria a tabela {@code shedlock}, o
 * {@code LockProvider} do contexto a usa, e uma segunda tentativa de pegar a mesma trava e negada enquanto a
 * primeira esta segurando (e so entao). E isto que impede lembrete/cobranca/NFS-e em dobro numa troca blue-green.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class TravaDasTarefasIntegrationTest {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.9");

  @DynamicPropertySource
  static void datasourceProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=azzo_app");
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private LockProvider lockProvider;
  @Autowired private JdbcTemplate jdbc;

  private static LockConfiguration trava(String nome) {
    return new LockConfiguration(Instant.now(), nome, Duration.ofMinutes(5), Duration.ZERO);
  }

  @Test
  void aMigrationCriaATabelaDaTrava() {
    Integer colunas =
        jdbc.queryForObject(
            "select count(*) from information_schema.columns where table_schema = 'azzo_app' and table_name = 'shedlock'"
                + " and column_name in ('name', 'lock_until', 'locked_at', 'locked_by')",
            Integer.class);
    assertThat(colunas).isEqualTo(4);
  }

  @Test
  void soUmaCopiaPegaATravaDeCadaVezEElaVoltaALivreAoSoltar() {
    Optional<SimpleLock> primeira = lockProvider.lock(trava("teste.trava-unica"));
    assertThat(primeira).as("a primeira copia pega a trava").isPresent();

    Optional<SimpleLock> segunda = lockProvider.lock(trava("teste.trava-unica"));
    assertThat(segunda).as("a segunda copia e negada enquanto a primeira segura").isEmpty();

    // Tarefas diferentes nao se bloqueiam entre si.
    Optional<SimpleLock> outraTarefa = lockProvider.lock(trava("teste.outra-tarefa"));
    assertThat(outraTarefa).isPresent();
    outraTarefa.get().unlock();

    primeira.get().unlock();
    Optional<SimpleLock> depoisDeSoltar = lockProvider.lock(trava("teste.trava-unica"));
    assertThat(depoisDeSoltar).as("solta a trava, a outra copia consegue").isPresent();
    depoisDeSoltar.get().unlock();
  }
}
