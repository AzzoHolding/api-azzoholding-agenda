package br.com.phdigitalcode.azzo.agenda.pro.config;

import javax.sql.DataSource;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;

/**
 * Trava distribuida das tarefas {@code @Scheduled} (ShedLock, tabela {@code shedlock}, V191).
 *
 * <p>Existe para que duas copias da API possam conviver (troca blue-green, ou uma reinicializacao em que a
 * copia nova sobe antes de a antiga cair): cada tarefa roda numa copia so, e nao em dobro (lembrete, cobranca,
 * NFS-e, expurgo). Toda tarefa agendada precisa de {@code @SchedulerLock}; o teste
 * {@code TravaDasTarefasAgendadasTest} reprova o build se alguma ficar sem.
 *
 * <p>O ShedLock so intercepta metodos <b>publicos e nao finais</b> (modo {@code PROXY_METHOD}): por isso os
 * metodos agendados sao {@code public}. O {@code defaultLockAtMostFor} e so a rede de seguranca para uma tarefa
 * que esquecer o {@code lockAtMostFor} proprio; as tarefas declaram o seu.
 *
 * <p>{@code usingDbTime()}: o relogio de referencia e o do Postgres, nao o de cada copia, e o SQL especifico do
 * Postgres evita conflito de INSERT na primeira vez que uma tarefa pega a trava.
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
public class TravaDeTarefasConfig {

  @Bean
  public LockProvider lockProvider(DataSource dataSource) {
    return new JdbcTemplateLockProvider(
        JdbcTemplateLockProvider.Configuration.builder()
            .withJdbcTemplate(new JdbcTemplate(dataSource))
            .usingDbTime()
            .build());
  }
}
