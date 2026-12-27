package br.com.phdigitalcode.azzo.agenda.pro.dto;

import java.math.BigDecimal;
import java.util.List;

/** Quanto o salao gastou no mes com mensagens, visto pelo dono. */
public final class CustosDoSalaoDtos {

  private CustosDoSalaoDtos() {}

  /**
   * @param situacao OK, SEM_CONEXAO (nunca conectou), SEM_VALOR (a Meta informou so a quantidade) ou
   *     INDISPONIVEL (a consulta falhou)
   * @param moeda ISO da conta na Meta; nula quando ela nao informa
   * @param total nulo quando a Meta nao informa o valor: nunca vira zero, que pareceria "de graca"
   */
  public record WhatsApp(
      String situacao, String moeda, BigDecimal total, long mensagensCobradas, long mensagensGratis, List<Categoria> categorias) {}

  public record Categoria(String categoria, long cobradas, long gratis, BigDecimal valor) {}

  /** Movimento do chat contado aqui no sistema, por canal: WHATSAPP, TELEGRAM, AREA_CLIENTE. */
  public record Canal(String canal, long recebidas, long enviadas, long comFalha) {}

  public record Resumo(String mes, WhatsApp whatsapp, List<Canal> canais) {}
}
