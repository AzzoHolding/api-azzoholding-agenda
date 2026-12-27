package br.com.phdigitalcode.azzo.agenda.pro.integration;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Cliente do agente novo (repositorio {@code agente}, {@code POST /agente/conversar}), que responde no lugar do
 * {@code api_assistant} nos saloes ligados na gestao. Quem decide entre os dois e
 * {@link br.com.phdigitalcode.azzo.agenda.pro.service.AtendimentoAutomatico}.
 *
 * <p>Ele consulta e grava a agenda de volta por {@code /api/v1/internal/assistant/**}, como o assistant.
 */
@Component
public class AgenteApiClient {

  /** O agente recusa mensagem maior (400). */
  static final int TAMANHO_MAXIMO = 500;

  /** So o que esta API usa da resposta; o agente devolve mais campos (ato, tom, entidades), para estudo. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Resposta(
      String resposta, String etapa, Map<String, String> dados, boolean concluida, boolean encaminharParaHumano) {}

  record Mensagem(String sessionId, String texto) {}

  private final RestClient restClient;
  private final boolean configurado;

  @Autowired
  public AgenteApiClient(
      @Value("${app.integration.agente-api.base-url:}") String baseUrl,
      @Value("${app.integration.agente-api.chave:}") String chave,
      @Value("${app.integration.agente-api.connect-timeout-ms:5000}") long connectTimeoutMs,
      @Value("${app.integration.agente-api.read-timeout-ms:15000}") long readTimeoutMs) {
    this.configurado = baseUrl != null && !baseUrl.isBlank() && chave != null && !chave.isBlank();
    SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
    fabrica.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
    fabrica.setReadTimeout(Duration.ofMillis(readTimeoutMs));
    this.restClient = configurado
        ? RestClient.builder().baseUrl(baseUrl.trim()).requestFactory(fabrica)
            .defaultHeader("X-Agente-Api-Key", chave.trim()).build()
        : null;
  }

  /** Construtor de teste: recebe um {@link RestClient} ja configurado. */
  AgenteApiClient(RestClient restClient) {
    this.restClient = restClient;
    this.configurado = true;
  }

  /** Ha endereco e chave neste ambiente? Sem eles nenhum salao pode ser ligado. */
  public boolean configurado() {
    return configurado;
  }

  /** {@code clienteId} pode ser nulo: ai o agente pergunta o nome, e nao cancela nem remarca. */
  public Resposta conversar(String sessao, UUID salaoId, UUID clienteId, String texto) {
    if (!configurado) throw new IllegalStateException("Agente nao configurado neste ambiente");
    String t = texto == null ? "" : texto.strip();
    if (t.length() > TAMANHO_MAXIMO) {
      // nao parte um emoji ao meio: metade de um par nao vira UTF-8
      int fim = Character.isHighSurrogate(t.charAt(TAMANHO_MAXIMO - 1)) ? TAMANHO_MAXIMO - 1 : TAMANHO_MAXIMO;
      t = t.substring(0, fim);
    }
    RestClient.RequestBodySpec pedido = restClient.post()
        .uri("/agente/conversar")
        .contentType(MediaType.APPLICATION_JSON)
        .header("X-Salao-Id", salaoId.toString());
    if (clienteId != null) pedido = pedido.header("X-Cliente-Id", clienteId.toString());
    return pedido.body(new Mensagem(sessao, t)).retrieve().body(Resposta.class);
  }
}
