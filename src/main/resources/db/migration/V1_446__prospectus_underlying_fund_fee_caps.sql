INSERT INTO investment_parameter_source (parameter_name, source_type, source_document, source_point)
VALUES
    ('UNDERLYING_FUND_ONGOING_CHARGES_CAP', 'PROSPECTUS',
     'Tuleva kohustuslike pensionifondide prospekt; Tuleva III Samba Pensionifondi prospekt; Tuleva Täiendava Kogumisfondi prospekt',
     'Tasud: jooksvate tasude või valitsemistasu piirmäär investeerimisfondide kohta, millesse Fondi vara investeeritakse'),
    ('UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP', 'PROSPECTUS',
     'Tuleva Täiendava Kogumisfondi prospekt',
     'Tasud: investeerimisfondide jooksvate tasude kaalutud keskmine piirmäär');

INSERT INTO investment_parameter (effective_date, parameter_name, fund_code, numeric_value)
VALUES
    ('2025-12-01', 'UNDERLYING_FUND_ONGOING_CHARGES_CAP', 'TUK75', 0.0025),
    ('2025-12-01', 'UNDERLYING_FUND_ONGOING_CHARGES_CAP', 'TUK00', 0.0025),
    ('2025-12-01', 'UNDERLYING_FUND_ONGOING_CHARGES_CAP', 'TUV100', 0.0025),
    ('2026-01-12', 'UNDERLYING_FUND_ONGOING_CHARGES_CAP', 'TKF100', 0.0035),
    ('2026-01-12', 'UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP', 'TKF100', 0.0015);
