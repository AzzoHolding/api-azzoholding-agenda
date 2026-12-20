package br.com.phdigitalcode.azzo.agenda.pro.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import br.com.phdigitalcode.azzo.agenda.pro.dto.SalonDtos;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Tenant;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantAddress;
import br.com.phdigitalcode.azzo.agenda.pro.exception.ApiClientErrorException;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditEventCommand;
import br.com.phdigitalcode.azzo.agenda.pro.integration.AuditService;
import br.com.phdigitalcode.azzo.agenda.pro.integration.MinioStorageService;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantAddressRepository;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantRepository;
import br.com.phdigitalcode.azzo.agenda.pro.security.AuthenticatedUser;
import br.com.phdigitalcode.azzo.agenda.pro.security.ContextoTenant;

/**
 * Cobre {@code modules/salon/application/ServicoSalonProfile.java} — espelha
 * {@code ServicoSalonProfileUnitTest} do original (atualizar/remover logo, exposicao de datas
 * especiais no perfil privado) e acrescenta os demais ramos (perfil publico, validacao de
 * documento, criacao de endereco novo, "salao nao encontrado").
 */
class ServicoSalonProfileTest {

  private ContextoTenant contextoTenant;
  private TenantRepository tenantRepository;
  private TenantAddressRepository tenantAddressRepository;
  private TenantOperationalSettingsService tenantOperationalSettingsService;
  private PublicBookingUrlService publicBookingUrlService;
  private MinioStorageService minioStorageService;
  private AuditService auditService;
  private ServicoSalonProfile service;

  @BeforeEach
  void setUp() {
    contextoTenant = new ContextoTenant();
    tenantRepository = mock(TenantRepository.class);
    tenantAddressRepository = mock(TenantAddressRepository.class);
    tenantOperationalSettingsService = mock(TenantOperationalSettingsService.class);
    publicBookingUrlService = mock(PublicBookingUrlService.class);
    minioStorageService = mock(MinioStorageService.class);
    auditService = mock(AuditService.class);
    service =
        new ServicoSalonProfile(
            contextoTenant,
            tenantRepository,
            tenantAddressRepository,
            tenantOperationalSettingsService,
            publicBookingUrlService,
            minioStorageService,
            auditService,
            mock(AuthenticatedUser.class));
  }

  private Tenant tenant(UUID tenantId) {
    Tenant tenant = new Tenant();
    tenant.setId(tenantId);
    tenant.setName("Salao QA");
    tenant.setSlug("salao-qa");
    tenant.setCreatedAt(Instant.now());
    return tenant;
  }

  @Test
  void deveAtualizarERemoverLogoDoSalao() {
    UUID tenantId = UUID.randomUUID();
    contextoTenant.definirTenantId(tenantId);
    Tenant tenant = tenant(tenantId);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    when(tenantAddressRepository.findById(tenantId)).thenReturn(Optional.empty());
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    when(tenantOperationalSettingsService.getSpecialClosureDates(tenantId)).thenReturn(List.of());
    when(publicBookingUrlService.buildPublicBookingUrl("salao-qa")).thenReturn("https://qa.local/agendar/salao-qa");
    String storageKey = "tenant/" + tenantId + "/salao/logo/logo.webp";
    when(minioStorageService.salvarArquivoSalaoLogo(any(), eq("logo.webp"), eq("image/webp"), eq(tenantId)))
        .thenReturn(storageKey);
    when(minioStorageService.gerarUrlAssinadaLeitura(storageKey, tenantId))
        .thenReturn("https://cdn.qa.local/" + storageKey);

    SalonDtos.SalonProfile atualizado = service.atualizarLogo("fake-image".getBytes(), "logo.webp", "image/webp");

    assertThat(tenant.getLogo()).isEqualTo(storageKey);
    assertThat(atualizado.logo).isEqualTo(storageKey);
    assertThat(atualizado.logoUrl).isEqualTo("https://cdn.qa.local/" + storageKey);
    verify(minioStorageService, never()).removerArquivoSalaoLogo(any(), any());

    SalonDtos.SalonProfile removido = service.removerLogo();

    assertThat(tenant.getLogo()).isNull();
    assertThat(removido.logo).isNull();
    assertThat(removido.logoUrl).isNull();
    verify(minioStorageService).removerArquivoSalaoLogo(storageKey, tenantId);
  }

  @Test
  void naoRemoveDoStorageQuandoLogoEhUrlExterna() {
    UUID tenantId = UUID.randomUUID();
    contextoTenant.definirTenantId(tenantId);
    Tenant tenant = tenant(tenantId);
    tenant.setLogo("https://cdn.externo/logo.png");
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    when(tenantAddressRepository.findById(tenantId)).thenReturn(Optional.empty());
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    when(tenantOperationalSettingsService.getSpecialClosureDates(tenantId)).thenReturn(List.of());
    when(publicBookingUrlService.buildPublicBookingUrl("salao-qa")).thenReturn("https://qa.local/agendar/salao-qa");

    SalonDtos.SalonProfile removido = service.removerLogo();

    assertThat(removido.logo).isNull();
    verify(minioStorageService, never()).removerArquivoSalaoLogo(any(), any());
  }

  @Test
  void deveExporDatasEspeciaisNoPerfilPrivado() {
    UUID tenantId = UUID.randomUUID();
    contextoTenant.definirTenantId(tenantId);
    Tenant tenant = tenant(tenantId);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    when(tenantAddressRepository.findById(tenantId)).thenReturn(Optional.empty());
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    SalonDtos.SpecialClosureDate item = new SalonDtos.SpecialClosureDate();
    item.date = "2026-12-25";
    item.reason = "Natal";
    when(tenantOperationalSettingsService.getSpecialClosureDates(tenantId)).thenReturn(List.of(item));
    when(publicBookingUrlService.buildPublicBookingUrl("salao-qa")).thenReturn("https://qa.local/agendar/salao-qa");

    SalonDtos.SalonProfile profile = service.obterPrivado();

    assertThat(profile.specialClosureDates).hasSize(1);
    assertThat(profile.specialClosureDates.get(0).date).isEqualTo("2026-12-25");
  }

  @Test
  void obterPrivadoFalhaQuandoSalaoNaoExiste() {
    UUID tenantId = UUID.randomUUID();
    contextoTenant.definirTenantId(tenantId);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.obterPrivado()).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void atualizarPrivadoExigeDocumentoValido() {
    UUID tenantId = UUID.randomUUID();
    contextoTenant.definirTenantId(tenantId);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant(tenantId)));

    SalonDtos.SalonProfile request = new SalonDtos.SalonProfile();
    request.salonCpfCnpj = null;

    assertThatThrownBy(() -> service.atualizarPrivado(request)).isInstanceOf(IllegalArgumentException.class);

    request.salonCpfCnpj = "123"; // nem 11 nem 14 digitos
    assertThatThrownBy(() -> service.atualizarPrivado(request)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void atualizarPrivadoNormalizaDocumentoECriaEnderecoNovo() {
    UUID tenantId = UUID.randomUUID();
    contextoTenant.definirTenantId(tenantId);
    Tenant tenant = tenant(tenantId);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    when(tenantAddressRepository.findById(tenantId)).thenReturn(Optional.empty());
    when(tenantAddressRepository.save(any(TenantAddress.class))).thenAnswer(inv -> inv.getArgument(0));
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    when(tenantOperationalSettingsService.getSpecialClosureDates(tenantId)).thenReturn(List.of());
    when(publicBookingUrlService.buildPublicBookingUrl("novo-slug")).thenReturn("https://qa.local/agendar/novo-slug");

    SalonDtos.SalonProfile request = new SalonDtos.SalonProfile();
    request.salonName = "Novo Nome";
    request.salonSlug = "novo-slug";
    request.salonCpfCnpj = "123.456.789-09";
    request.city = "Sao Paulo";
    request.state = "SP";
    request.businessHours = List.of();
    request.specialClosureDates = List.of();

    SalonDtos.SalonProfile result = service.atualizarPrivado(request);

    assertThat(tenant.getDocument()).isEqualTo("12345678909");
    assertThat(tenant.getName()).isEqualTo("Novo Nome");
    assertThat(result.city).isEqualTo("Sao Paulo");
    verify(tenantAddressRepository).save(any(TenantAddress.class));
    verify(tenantOperationalSettingsService).updateBusinessHoursList(tenantId, request.businessHours);
    verify(tenantOperationalSettingsService).updateSpecialClosureDates(tenantId, request.specialClosureDates);
  }

  @Test
  void atualizarPrivadoReusaEnderecoExistente() {
    UUID tenantId = UUID.randomUUID();
    contextoTenant.definirTenantId(tenantId);
    Tenant tenant = tenant(tenantId);
    TenantAddress existingAddress = new TenantAddress();
    existingAddress.setTenantId(tenantId);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    when(tenantAddressRepository.findById(tenantId)).thenReturn(Optional.of(existingAddress));
    when(tenantAddressRepository.save(any(TenantAddress.class))).thenAnswer(inv -> inv.getArgument(0));
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    when(tenantOperationalSettingsService.getSpecialClosureDates(tenantId)).thenReturn(List.of());
    when(publicBookingUrlService.buildPublicBookingUrl(any())).thenReturn("https://qa.local/agendar/slug");

    SalonDtos.SalonProfile request = new SalonDtos.SalonProfile();
    request.salonCpfCnpj = "11222333000181"; // 14 digitos (CNPJ valido)
    request.street = "Rua Nova";

    service.atualizarPrivado(request);

    assertThat(existingAddress.getStreet()).isEqualTo("Rua Nova");
    verify(tenantAddressRepository).save(existingAddress);
  }

  // ─── limite de trocas do CPF/CNPJ ───────────────────────────────────────

  private SalonDtos.SalonProfile pedidoComDocumento(String documento) {
    SalonDtos.SalonProfile request = new SalonDtos.SalonProfile();
    request.salonName = "Salao QA";
    request.salonSlug = "salao-qa";
    request.salonCpfCnpj = documento;
    return request;
  }

  private Tenant tenantComDocumento(UUID tenantId, String documento, int trocas) {
    contextoTenant.definirTenantId(tenantId);
    Tenant tenant = tenant(tenantId);
    tenant.setDocument(documento);
    tenant.setDocumentChangeCount(trocas);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    when(tenantAddressRepository.findById(tenantId)).thenReturn(Optional.empty());
    when(tenantAddressRepository.save(any(TenantAddress.class))).thenAnswer(inv -> inv.getArgument(0));
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    when(tenantOperationalSettingsService.getSpecialClosureDates(tenantId)).thenReturn(List.of());
    when(publicBookingUrlService.buildPublicBookingUrl(any())).thenReturn("https://qa.local/agendar/salao-qa");
    return tenant;
  }

  @Test
  void definirOPrimeiroDocumentoDeSalaoLegadoNaoGastaTroca() {
    Tenant tenant = tenantComDocumento(UUID.randomUUID(), null, 0);

    SalonDtos.SalonProfile result = service.atualizarPrivado(pedidoComDocumento("12345678909"));

    assertThat(tenant.getDocumentChangeCount()).isZero();
    assertThat(result.documentChangesRemaining).isEqualTo(2);
    assertThat(result.documentChangeLimit).isEqualTo(2);
  }

  /** A tela reenvia o perfil inteiro a cada gravacao, com o documento igual. */
  @Test
  void reenviarOMesmoDocumentoNaoGastaTroca() {
    Tenant tenant = tenantComDocumento(UUID.randomUUID(), "12345678909", 0);

    service.atualizarPrivado(pedidoComDocumento("123.456.789-09"));

    assertThat(tenant.getDocumentChangeCount()).isZero();
  }

  @Test
  void trocarODocumentoGastaUmaTrocaEInformaQuantasRestam() {
    Tenant tenant = tenantComDocumento(UUID.randomUUID(), "12345678909", 0);

    SalonDtos.SalonProfile primeira = service.atualizarPrivado(pedidoComDocumento("98765432100"));
    assertThat(tenant.getDocument()).isEqualTo("98765432100");
    assertThat(primeira.documentChangesRemaining).isEqualTo(1);

    SalonDtos.SalonProfile segunda = service.atualizarPrivado(pedidoComDocumento("11222333000181"));
    assertThat(tenant.getDocument()).isEqualTo("11222333000181");
    assertThat(segunda.documentChangesRemaining).isZero();
  }

  @Test
  void aTerceiraTrocaERecusadaENadaMuda() {
    Tenant tenant = tenantComDocumento(UUID.randomUUID(), "11222333000181", 2);
    SalonDtos.SalonProfile pedido = pedidoComDocumento("98765432100");
    pedido.salonName = "Outro Nome";

    assertThatThrownBy(() -> service.atualizarPrivado(pedido))
        .isInstanceOfSatisfying(
            ApiClientErrorException.class,
            erro -> {
              assertThat(erro.getStatus()).isEqualTo(409);
              assertThat(erro.getMessage()).contains("2 vezes").contains("suporte");
            });

    assertThat(tenant.getDocument()).isEqualTo("11222333000181");
    assertThat(tenant.getName()).isEqualTo("Salao QA");
    assertThat(tenant.getDocumentChangeCount()).isEqualTo(2);
  }

  @Test
  void noLimiteAindaPodeGravarOutrosCamposComODocumentoIgual() {
    Tenant tenant = tenantComDocumento(UUID.randomUUID(), "11222333000181", 2);
    SalonDtos.SalonProfile pedido = pedidoComDocumento("11.222.333/0001-81");
    pedido.salonName = "Novo Nome";

    SalonDtos.SalonProfile result = service.atualizarPrivado(pedido);

    assertThat(tenant.getName()).isEqualTo("Novo Nome");
    assertThat(result.documentChangesRemaining).isZero();
  }

  @Test
  void obterPublicoMontaPerfilPublicoSemDadosPrivados() {
    UUID tenantId = UUID.randomUUID();
    Tenant tenant = tenant(tenantId);
    tenant.setLogo("logokey.webp");
    when(tenantRepository.findBySlug("salao-qa")).thenReturn(Optional.of(tenant));
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    when(publicBookingUrlService.buildPublicBookingUrl("salao-qa")).thenReturn("https://qa.local/agendar/salao-qa");
    when(minioStorageService.gerarUrlAssinadaLeitura("logokey.webp", tenantId))
        .thenReturn("https://cdn.qa.local/logokey.webp");

    SalonDtos.PublicSalonProfile publico = service.obterPublico("salao-qa");

    assertThat(publico.salonName).isEqualTo("Salao QA");
    assertThat(publico.publicBookingUrl).isEqualTo("https://qa.local/agendar/salao-qa");
    assertThat(publico.logoUrl).isEqualTo("https://cdn.qa.local/logokey.webp");
    assertThat(publico.depositRequired).isFalse();
    assertThat(publico.depositAmount).isNull();
  }

  @Test
  void obterPublicoFalhaQuandoSlugNaoExiste() {
    when(tenantRepository.findBySlug("inexistente")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.obterPublico("inexistente")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resolveLogoUrlDevolveNuloQuandoStorageFalha() {
    UUID tenantId = UUID.randomUUID();
    contextoTenant.definirTenantId(tenantId);
    Tenant tenant = tenant(tenantId);
    tenant.setLogo("logokey.webp");
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    when(tenantAddressRepository.findById(tenantId)).thenReturn(Optional.empty());
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    when(tenantOperationalSettingsService.getSpecialClosureDates(tenantId)).thenReturn(List.of());
    when(publicBookingUrlService.buildPublicBookingUrl("salao-qa")).thenReturn("https://qa.local/agendar/salao-qa");
    when(minioStorageService.gerarUrlAssinadaLeitura("logokey.webp", tenantId))
        .thenThrow(new IllegalStateException("storage indisponivel"));

    SalonDtos.SalonProfile profile = service.obterPrivado();

    assertThat(profile.logoUrl).isNull();
  }

  // ---- SEG-006: endereco de agendamento (slug) validado ---------------------------------------------

  private Tenant salaoComSlug(String slugAtual) {
    Tenant tenant = tenantComDocumento(UUID.randomUUID(), "12345678909", 0);
    tenant.setSlug(slugAtual);
    return tenant;
  }

  private SalonDtos.SalonProfile pedidoComSlug(String slug) {
    SalonDtos.SalonProfile request = pedidoComDocumento("12345678909");
    request.salonSlug = slug;
    return request;
  }

  @Test
  void slugValidoENaoUsadoPorOutroSalaoEGravado() {
    Tenant tenant = salaoComSlug("studio-bella-a1b2c3");
    when(tenantRepository.findBySlug("studio-bella")).thenReturn(Optional.empty());

    service.atualizarPrivado(pedidoComSlug("studio-bella"));

    assertThat(tenant.getSlug()).isEqualTo("studio-bella");
  }

  @Test
  void slugEmMaiusculaEComEspacosNasPontasEhNormalizado() {
    Tenant tenant = salaoComSlug("antigo");
    when(tenantRepository.findBySlug("studio-bella")).thenReturn(Optional.empty());

    service.atualizarPrivado(pedidoComSlug("  Studio-Bella "));

    assertThat(tenant.getSlug()).isEqualTo("studio-bella");
  }

  @Test
  void slugForaDoFormatoEhRecusadoESalaoFicaComOAntigo() {
    String[] ruins = {
      "ab", "a".repeat(81), "com espaco", "acentuaçao", "-comeca", "termina-", "duplo--hifen",
      "com_underline", "pon.to", "barra/x", "<script>", "../admin"
    };
    for (String ruim : ruins) {
      Tenant tenant = salaoComSlug("antigo");

      assertThatThrownBy(() -> service.atualizarPrivado(pedidoComSlug(ruim)))
          .as(ruim)
          .isInstanceOf(ApiClientErrorException.class)
          .hasMessageContaining("Endereço de agendamento inválido");
      assertThat(tenant.getSlug()).as(ruim).isEqualTo("antigo");
    }
    verify(tenantRepository, never()).save(any());
  }

  @Test
  void slugJaUsadoPorOutroSalaoDa409ComMensagemClara() {
    salaoComSlug("antigo");
    Tenant outro = new Tenant();
    outro.setId(UUID.randomUUID());
    outro.setSlug("studio-bella");
    when(tenantRepository.findBySlug("studio-bella")).thenReturn(Optional.of(outro));

    assertThatThrownBy(() -> service.atualizarPrivado(pedidoComSlug("studio-bella")))
        .isInstanceOf(ApiClientErrorException.class)
        .hasMessageContaining("já esta em uso por outro salão");
  }

  /** A tela reenvia o perfil inteiro a cada gravacao: o proprio slug nao e "outro salao". */
  @Test
  void reenviarOProprioSlugNaoEConflito() {
    Tenant tenant = salaoComSlug("studio-bella");
    when(tenantRepository.findBySlug("studio-bella")).thenReturn(Optional.of(tenant));

    service.atualizarPrivado(pedidoComSlug("studio-bella"));

    assertThat(tenant.getSlug()).isEqualTo("studio-bella");
  }

  /** Salao antigo com slug fora do formato novo continua podendo salvar o resto do perfil. */
  @Test
  void slugLegadoForaDoFormatoNaoTravaOSalvamento() {
    Tenant tenant = salaoComSlug("Salao_Antigo.2020");

    service.atualizarPrivado(pedidoComSlug("Salao_Antigo.2020"));

    assertThat(tenant.getSlug()).isEqualTo("Salao_Antigo.2020");
  }

  @Test
  void slugVazioNaoAlteraOEnderecoAtual() {
    Tenant tenant = salaoComSlug("studio-bella");

    service.atualizarPrivado(pedidoComSlug(null));
    service.atualizarPrivado(pedidoComSlug("  "));

    assertThat(tenant.getSlug()).isEqualTo("studio-bella");
  }

  // ---- SEG-006: a alteracao do perfil deixa trilha --------------------------------------------------

  @Test
  void alterarOPerfilRegistraAuditoriaSemOValorDoDocumento() {
    Tenant tenant = salaoComSlug("antigo");
    tenant.setDocument("98765432100");
    when(tenantRepository.findBySlug("novo-endereco")).thenReturn(Optional.empty());

    service.atualizarPrivado(pedidoComSlug("novo-endereco"));

    ArgumentCaptor<AuditEventCommand> comando = ArgumentCaptor.forClass(AuditEventCommand.class);
    verify(auditService).recordSuccess(comando.capture());
    assertThat(comando.getValue().action).isEqualTo("SALON_PROFILE_UPDATED");
    assertThat(comando.getValue().before.toString()).contains("antigo");
    assertThat(comando.getValue().after.toString()).contains("novo-endereco");
    assertThat(comando.getValue().metadata.toString()).contains("documentChanged=true");
    // O documento (dado pessoal/fiscal) nunca vai para a trilha: so se ele mudou.
    String tudo = comando.getValue().before + "|" + comando.getValue().after + "|" + comando.getValue().metadata;
    assertThat(tudo).doesNotContain("98765432100").doesNotContain("12345678909");
  }

  // ─── Comodidades (V192, 20/12/2026) ───────────────────────────────────────

  private SalonDtos.SalonProfile pedidoValido() {
    SalonDtos.SalonProfile request = new SalonDtos.SalonProfile();
    request.salonName = "Salao QA";
    request.salonSlug = "salao-qa";
    request.salonCpfCnpj = "123.456.789-09";
    request.businessHours = List.of();
    request.specialClosureDates = List.of();
    return request;
  }

  private Tenant prepararGravacao(UUID tenantId) {
    contextoTenant.definirTenantId(tenantId);
    Tenant tenant = tenant(tenantId);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    when(tenantAddressRepository.findById(tenantId)).thenReturn(Optional.empty());
    when(tenantAddressRepository.save(any(TenantAddress.class))).thenAnswer(inv -> inv.getArgument(0));
    when(tenantOperationalSettingsService.getBusinessHoursDaTabela(tenantId)).thenReturn(List.of());
    when(tenantOperationalSettingsService.getSpecialClosureDates(tenantId)).thenReturn(List.of());
    return tenant;
  }

  @Test
  void gravaAsComodidadesEDevolveNoPerfil() {
    UUID tenantId = UUID.randomUUID();
    Tenant tenant = prepararGravacao(tenantId);
    SalonDtos.SalonProfile request = pedidoValido();
    request.amenities = new SalonDtos.Amenities();
    request.amenities.hasParking = true;
    request.amenities.acceptsCreditCard = false;
    request.amenities.acceptsDebitCard = true;
    request.amenities.lateToleranceMinutes = 15;
    request.amenities.acceptsChildren = true;
    request.amenities.hasAccessibilityRamp = null; // nao informado

    SalonDtos.SalonProfile result = service.atualizarPrivado(request);

    assertThat(tenant.getHasParking()).isTrue();
    assertThat(tenant.getAcceptsCreditCard()).isFalse();
    assertThat(tenant.getAcceptsDebitCard()).isTrue();
    assertThat(tenant.getLateToleranceMinutes()).isEqualTo(15);
    assertThat(tenant.getAcceptsChildren()).isTrue();
    assertThat(tenant.getHasAccessibilityRamp()).isNull();
    assertThat(result.amenities.lateToleranceMinutes).isEqualTo(15);
    assertThat(result.amenities.acceptsCreditCard).isFalse();
    assertThat(result.amenities.hasAccessibilityRamp).isNull();
  }

  @Test
  void perfilSemOBlocoDeComodidadesNaoApagaOQueODonoMarcou() {
    UUID tenantId = UUID.randomUUID();
    Tenant tenant = prepararGravacao(tenantId);
    tenant.setHasParking(true);
    tenant.setLateToleranceMinutes(10);

    service.atualizarPrivado(pedidoValido()); // amenities == null

    assertThat(tenant.getHasParking()).isTrue();
    assertThat(tenant.getLateToleranceMinutes()).isEqualTo(10);
  }

  @Test
  void toleranciaForaDeZeroACentoEVinteERecusada() {
    Tenant tenant = tenant(UUID.randomUUID());
    for (int invalida : new int[] {-1, 121}) {
      SalonDtos.Amenities a = new SalonDtos.Amenities();
      a.lateToleranceMinutes = invalida;
      a.hasParking = true;
      assertThatThrownBy(() -> ServicoSalonProfile.aplicarComodidades(tenant, a))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Tolerância de atraso inválida");
      assertThat(tenant.getHasParking()).as("nada gravado pela metade").isNull();
    }
    SalonDtos.Amenities limite = new SalonDtos.Amenities();
    limite.lateToleranceMinutes = 120;
    ServicoSalonProfile.aplicarComodidades(tenant, limite);
    assertThat(tenant.getLateToleranceMinutes()).isEqualTo(120);
  }

  @Test
  void salaoQueNuncaRespondeuTemTudoComoNaoInformado() {
    SalonDtos.Amenities a = ServicoSalonProfile.comodidadesDe(tenant(UUID.randomUUID()));

    assertThat(a.hasParking).isNull();
    assertThat(a.acceptsCreditCard).isNull();
    assertThat(a.acceptsDebitCard).isNull();
    assertThat(a.lateToleranceMinutes).isNull();
    assertThat(a.acceptsChildren).isNull();
    assertThat(a.hasAccessibilityRamp).isNull();
  }
}
