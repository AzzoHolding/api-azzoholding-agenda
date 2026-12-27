-- Quem responde a cliente (26/12/2026): por salao, a gestao escolhe entre o api_assistant (false, como sempre foi) e o
-- agente novo (true). Coluna aditiva com DEFAULT: nenhum salao muda de comportamento ao subir esta versao.
ALTER TABLE tenant_whatsapp_config ADD COLUMN IF NOT EXISTS agente_ativo boolean NOT NULL DEFAULT false;
