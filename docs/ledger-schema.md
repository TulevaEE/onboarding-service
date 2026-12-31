# Ledger Schema

```mermaid
erDiagram
    Account {
        UUID id PK
        String name "nullable"
        AccountPurpose purpose "USER_ACCOUNT | SYSTEM_ACCOUNT"
        AccountType accountType "ASSET | LIABILITY | EQUITY | INCOME | EXPENSE | OFF_BALANCE"
        AssetType assetType "EUR | FUND_UNIT"
        UUID owner_party_id FK "nullable"
        JSONB metadata "nullable"
        Instant createdAt
    }

    Transaction {
        UUID id PK
        TransactionType transactionType
        Instant transactionDate
        UUID externalReference "nullable"
        JSONB metadata
        Instant createdAt
    }

    Entry {
        UUID id PK
        BigDecimal amount "numeric, max 15 integer digits and 5 decimals"
        AssetType assetType "EUR | FUND_UNIT"
        UUID account_id FK
        UUID transaction_id FK
        JSONB metadata "nullable"
        Instant createdAt
    }

    Account ||--o{ Entry : "has"
    Transaction ||--|{ Entry : "has (min 2)"
```
