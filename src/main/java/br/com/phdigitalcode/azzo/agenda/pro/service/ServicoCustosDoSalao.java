package br.com.phdigitalcode.azzo.agenda.pro.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import br.com.phdigitalcode.azzo.agenda.pro.dto.CustosDoSalaoDtos.Canal;
import br.com.phdigitalcode.azzo.agenda.pro.dto.CustosDoSalaoDtos.Categoria;
import br.com.phdigitalcode.azzo.agenda.pro.dto.CustosDoSalaoDtos.Resumo;
import br.com.phdigitalcode.azzo.agenda.pro.dto.CustosDoSalaoDtos.WhatsApp;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantWhatsAppConfig;
import br.com.phdigitalcode.azzo.agenda.pro.integration.WhatsAppClient;
import br.com.phdigitalcode.azzo.agenda.pro.integration.WhatsAppClient.CustosDaMeta;
import br.com.phdigitalcode.azzo.agenda.pro.integration.WhatsAppClient.PontoDeCusto;
import br.com.phdigitalcode.azzo.agenda.pro.repository.ChatMessageRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantWhatsAppConfigRepository;
import br.com.phdigitalcode.azzo.agenda.pro.security.ContextoTenant;

/**
 * Custo do salao no mes. O dinheiro vem da Meta, que cobra direto da conta do salao: aqui nada e
 * calculado por tabela de preco. A consulta falhar nao derruba a tela, que ainda mostra o movimento.
 */
@Service
public class ServicoCustosDoSalao {

  private static final Logger LOG = LoggerFactory.getLogger(ServicoCustosDoSalao.class);
  private static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
  /** A Meta guarda 1 ano; o mes corrente mais 11 cabem sempre. */
  static final int MESES_CONSULTAVEIS = 12;

  private final ContextoTenant contextoTenant;
  private final TenantWhatsAppConfigRepository configuracoes;
  private final WhatsAppClient whatsAppClient;
  private final ChatMessageRepository mensagens;
  private final Clock relogio;

  @Autowired
  public ServicoCustosDoSalao(
      ContextoTenant contextoTenant,
      TenantWhatsAppConfigRepository configuracoes,
      WhatsAppClient whatsAppClient,
      ChatMessageRepository mensagens) {
    this(contextoTenant, configuracoes, whatsAppClient, mensagens, Clock.systemUTC());
  }

  ServicoCustosDoSalao(
      ContextoTenant contextoTenant,
      TenantWhatsAppConfigRepository configuracoes,
      WhatsAppClient whatsAppClient,
      ChatMessageRepository mensagens,
      Clock relogio) {
    this.contextoTenant = contextoTenant;
    this.configuracoes = configuracoes;
    this.whatsAppClient = whatsAppClient;
    this.mensagens = mensagens;
    this.relogio = relogio;
  }

  public Resumo doMes(String mesPedido) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    YearMonth mes = mesValido(mesPedido);
    Instant inicio = mes.atDay(1).atStartOfDay(FUSO).toInstant();
    Instant fimDoMes = mes.plusMonths(1).atDay(1).atStartOfDay(FUSO).toInstant();
    Instant agora = relogio.instant();
    Instant fim = fimDoMes.isAfter(agora) ? agora : fimDoMes;

    List<Canal> canais = mensagens.movimentoPorCanal(tenantId, inicio, fimDoMes).stream()
        .map(l -> new Canal(
            (String) l[0], ((Number) l[1]).longValue(), ((Number) l[2]).longValue(), ((Number) l[3]).longValue()))
        .toList();
    return new Resumo(mes.toString(), whatsapp(tenantId, inicio, fim), canais);
  }

  private WhatsApp whatsapp(UUID tenantId, Instant inicio, Instant fim) {
    TenantWhatsAppConfig config = configuracoes.findById(tenantId).orElse(null);
    if (config == null || vazio(config.getWhatsappAccessTokenEnc()) || vazio(config.getWhatsappBusinessAccountId())) {
      return semValor("SEM_CONEXAO");
    }
    try {
      return somar(whatsAppClient.consultarCustos(config, inicio, fim));
    } catch (RuntimeException e) {
      LOG.warn("custos.meta.indisponivel tenantId={} motivo={}", tenantId, e.getMessage());
      return semValor("INDISPONIVEL");
    }
  }

  private static WhatsApp somar(CustosDaMeta custos) {
    var porCategoria = new TreeMap<String, Categoria>();
    boolean faltaValor = false;
    for (PontoDeCusto p : custos.pontos()) {
      // So REGULAR e cobrada; os outros tipos sao as faixas gratis.
      boolean cobrada = "REGULAR".equals(p.tipo());
      faltaValor |= cobrada && p.valor() == null && p.quantidade() > 0;
      porCategoria.merge(
          p.categoria(),
          new Categoria(p.categoria(), cobrada ? p.quantidade() : 0, cobrada ? 0 : p.quantidade(), zeroSeNulo(p.valor())),
          (a, b) -> new Categoria(a.categoria(), a.cobradas() + b.cobradas(), a.gratis() + b.gratis(), a.valor().add(b.valor())));
    }
    boolean semValor = faltaValor;
    List<Categoria> categorias = porCategoria.values().stream()
        .map(c -> semValor ? new Categoria(c.categoria(), c.cobradas(), c.gratis(), null) : c)
        .sorted(Comparator.comparing(Categoria::cobradas).reversed())
        .toList();
    BigDecimal total = semValor ? null : categorias.stream().map(Categoria::valor).reduce(BigDecimal.ZERO, BigDecimal::add);
    return new WhatsApp(
        semValor ? "SEM_VALOR" : "OK",
        custos.moeda(),
        total,
        categorias.stream().mapToLong(Categoria::cobradas).sum(),
        categorias.stream().mapToLong(Categoria::gratis).sum(),
        categorias);
  }

  private YearMonth mesValido(String pedido) {
    YearMonth atual = YearMonth.now(relogio.withZone(FUSO));
    if (vazio(pedido)) return atual;
    YearMonth mes;
    try {
      mes = YearMonth.parse(pedido.trim());
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException("Mês inválido. Use o formato AAAA-MM.");
    }
    if (mes.isAfter(atual) || mes.isBefore(atual.minusMonths(MESES_CONSULTAVEIS - 1L))) {
      throw new IllegalArgumentException("Só é possível consultar os últimos " + MESES_CONSULTAVEIS + " meses.");
    }
    return mes;
  }

  private static WhatsApp semValor(String situacao) {
    return new WhatsApp(situacao, null, null, 0, 0, List.of());
  }

  private static BigDecimal zeroSeNulo(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v;
  }

  private static boolean vazio(String s) {
    return s == null || s.isBlank();
  }
}
