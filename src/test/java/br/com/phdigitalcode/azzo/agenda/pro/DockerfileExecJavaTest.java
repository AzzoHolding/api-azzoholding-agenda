package br.com.phdigitalcode.azzo.agenda.pro;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * O ENTRYPOINT precisa fazer {@code exec} do Java. Sem o {@code exec}, o PID 1 do conteiner e o {@code sh}, que ignora o
 * SIGTERM: o {@code docker stop} (Watchtower, troca blue-green) espera o prazo inteiro e mata a JVM com SIGKILL, e o
 * desligamento gracioso ({@code server.shutdown=graceful}, ShedLock, tarefas em curso) nunca roda. Visto em producao em
 * 12/12/2026 (PID 1 = {@code sh -c java ...}, saida 137). O ensaio {@code infra/implantacao/teste/real/ensaio-real.sh}
 * prova o comportamento com a imagem de verdade; este teste impede a regressao no proprio Dockerfile.
 */
class DockerfileExecJavaTest {

  @Test
  void entrypointFazExecDoJavaParaReceberOSigterm() throws Exception {
    String dockerfile = Files.readString(Path.of("Dockerfile"));
    String entrypoint =
        dockerfile.lines().filter(l -> l.stripLeading().startsWith("ENTRYPOINT")).findFirst().orElse("");
    assertThat(entrypoint).as("ENTRYPOINT do Dockerfile").contains("exec java");
  }
}
