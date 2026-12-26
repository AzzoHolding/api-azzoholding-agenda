package br.com.phdigitalcode.azzo.agenda.pro.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class AgenteApiClientTest {

  private static final UUID SALAO = UUID.randomUUID();
  private static final UUID CLIENTE = UUID.randomUUID();
  // resposta real do agente (26/12/2026), com os campos que esta API ignora
  private static final String RESPOSTA = """
      {"sessionId":"abc","resposta":"Que dia fica melhor?","opcoes":["amanhã"],"etapa":"DATA","dados":{"servico":"Corte"},
       "concluida":false,"encaminharParaHumano":false,"ato":"agendar","confiancaAto":0.98,"atosExtras":[],"tom":"neutro",
       "registro":"neutro","entidades":[{"tipo":"SERVICO","texto":"corte"}]}""";

  private MockRestServiceServer servidor;
  private AgenteApiClient cliente;

  @BeforeEach
  void preparar() {
    RestClient.Builder b = RestClient.builder().baseUrl("http://agente.test");
    servidor = MockRestServiceServer.bindTo(b).build();
    cliente = new AgenteApiClient(b.defaultHeader("X-Agente-Api-Key", "chave").build());
  }

  @Test
  void mandaChaveSalaoEClienteELeAResposta() {
    servidor.expect(requestTo("http://agente.test/agente/conversar"))
        .andExpect(header("X-Agente-Api-Key", "chave"))
        .andExpect(header("X-Salao-Id", SALAO.toString()))
        .andExpect(header("X-Cliente-Id", CLIENTE.toString()))
        .andExpect(jsonPath("$.sessionId").value("sessao"))
        .andExpect(jsonPath("$.texto").value("quero um corte"))
        .andRespond(withSuccess(RESPOSTA, MediaType.APPLICATION_JSON));

    AgenteApiClient.Resposta r = cliente.conversar("sessao", SALAO, CLIENTE, " quero um corte ");

    assertThat(r.resposta()).isEqualTo("Que dia fica melhor?");
    assertThat(r.etapa()).isEqualTo("DATA");
    assertThat(r.dados()).containsEntry("servico", "Corte");
    assertThat(r.encaminharParaHumano()).isFalse();
    servidor.verify();
  }

  @Test
  void semClienteNaoMandaOHeaderETextoLongoECortadoSemPartirEmoji() {
    servidor.expect(requestTo("http://agente.test/agente/conversar"))
        .andExpect(headerDoesNotExist("X-Cliente-Id"))
        .andExpect(jsonPath("$.texto").value("a".repeat(499)))
        .andRespond(withSuccess(RESPOSTA, MediaType.APPLICATION_JSON));

    cliente.conversar("sessao", SALAO, null, "a".repeat(499) + "😊 e mais texto");
    servidor.verify();
  }

  @Test
  void semEnderecoOuSemChaveFicaIndisponivel() {
    assertThat(new AgenteApiClient("", "chave", 1000, 1000).configurado()).isFalse();
    AgenteApiClient semChave = new AgenteApiClient("http://agente.test", " ", 1000, 1000);
    assertThat(semChave.configurado()).isFalse();
    assertThatThrownBy(() -> semChave.conversar("s", SALAO, null, "oi")).isInstanceOf(IllegalStateException.class);
    assertThat(new AgenteApiClient("http://agente.test", "chave", 1000, 1000).configurado()).isTrue();
  }
}
