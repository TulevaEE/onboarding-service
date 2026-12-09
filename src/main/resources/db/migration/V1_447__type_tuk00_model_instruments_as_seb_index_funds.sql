UPDATE investment_model_portfolio_allocation
SET instrument_type = 'FUND',
    order_venue = 'SEB'
WHERE fund_code = 'TUK00'
  AND isin IN ('IE0005032192', 'IE0031080751', 'LU0826455353', 'LU0839970364')
  AND instrument_type IS NULL
  AND order_venue IS NULL;
