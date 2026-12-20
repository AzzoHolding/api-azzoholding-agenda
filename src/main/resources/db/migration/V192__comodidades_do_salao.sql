-- Comodidades do salao (20/12/2026): o dono marca na configuracao se tem estacionamento, se aceita cartao de
-- credito e de debito, a tolerancia de atraso em minutos, se aceita criancas e se tem rampa de acesso. Servem
-- para responder a cliente (rota publica usada por um GPT externo). Colunas aditivas e ANULAVEIS: NULL quer
-- dizer "o salao nao informou" (diferente de "nao"), para nada ser afirmado sem o dono ter respondido.
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS has_parking boolean;
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS accepts_credit_card boolean;
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS accepts_debit_card boolean;
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS late_tolerance_minutes integer;
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS accepts_children boolean;
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS has_accessibility_ramp boolean;

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_tenants_late_tolerance_minutes') THEN
    ALTER TABLE tenants ADD CONSTRAINT ck_tenants_late_tolerance_minutes
      CHECK (late_tolerance_minutes IS NULL OR late_tolerance_minutes BETWEEN 0 AND 120);
  END IF;
END $$;
