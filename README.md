# Aevum Pay

Non-custodial invoice payments on [QDay Aevum Testnet](https://qday.io/builder-challenge), submitted to the **Invoice Payments** track of [Aevum Builder Challenge #1](https://dorahacks.io/hackathon/qday).

QDay Aevum 测试网上的非托管发票支付，参加 [Aevum Builder Challenge #1](https://dorahacks.io/hackathon/qday) 的 **Invoice Payments**（发票支付）赛道。

[Live demo / 在线演示](https://pay.43-167-176-164.sslip.io) · [Demo video / 演示视频](https://youtu.be/MPwTX8sFz2E) · [AI agent payments / AI 代理支付](#agent-payments--ai-代理支付) · [Contract / 合约](https://explorer-test.qday.info/address/0x9805A9D183F908AD1B3dC192B014080240851058) · [Hackathon / 比赛页](https://dorahacks.io/hackathon/qday)

## Architecture / 系统架构

Overall architecture of Aevum Pay: invoice payments and AI agent payments in one picture. The chain is the source of truth; the database is a read model. The agent-specific diagrams and the step-by-step payment flow are further down in [Architecture and one payment, step by step](#architecture-and-one-payment-step-by-step--架构与一笔付款的完整流程).

Aevum Pay 整体架构：发票支付与 AI 代理支付放在同一张图里。链是唯一真相，数据库是读模型。代理支付的专用架构图和逐步流程见下方「架构与一笔付款的完整流程」。

![Aevum Pay overall architecture / Aevum Pay 整体架构](docs/architecture.png)

<details>
<summary>Mermaid source / Mermaid 源码</summary>

```mermaid
flowchart LR
  subgraph U["Users and wallets / 用户与钱包"]
    direction LR
    MB["Merchant browser<br/>OKX Wallet / MetaMask<br/>商家浏览器"]
    PB["Payer browser<br/>OKX Wallet / MetaMask<br/>付款人浏览器"]
    OB["Vault owner browser<br/>OKX Wallet / MetaMask<br/>金库主人浏览器"]
  end

  subgraph APP["Aevum Pay application: static frontend served by Spring Boot, behind Caddy / Aevum Pay 应用"]
    direction TB
    subgraph FE["Static frontend / 静态前端"]
      direction LR
      DASH["Merchant dashboard /<br/>商家后台"]
      PAY["Pay page /pay/{id} + receipt<br/>付款页 + 收据"]
      AGP["AI agent page /agent<br/>AI 代理页"]
    end
    subgraph BE["Spring Boot backend / Spring Boot 后端"]
      direction LR
      INV["Invoice API<br/>发票接口"]
      AGT["Agent module / AI 代理模块<br/>1 rate limit 限流<br/>2 owner personal_sign authorization 主人签名授权<br/>3 DeepSeek parse, rule-based fallback 解析，规则兜底<br/>4 PolicyChecker, 11 rules 11 条策略检查<br/>5 eth_call simulation 链上模拟<br/>6 agent key sends agentPay 代理钥匙发送"]
      IDX["Chain indexer<br/>eth_getLogs + confirmations,<br/>reorg rollback, reconciliation<br/>链上索引：确认数、重组回退、对账"]
      WH["Webhook dispatcher<br/>HMAC-SHA256 signed, retries<br/>Webhook：HMAC 签名、重试"]
      DB[("Database: Postgres, H2 locally<br/>read model, rebuildable from chain<br/>数据库：读模型")]
    end
  end

  subgraph CH["QDay Aevum Testnet, chain 44005 / 测试网"]
    direction LR
    AV["AgentVault 0xcB81…4150<br/>+ AgentVaultFactory<br/>代理金库 + 工厂"]
    IP["InvoicePayment<br/>invoice contract<br/>发票合约"]
    TK["tUSD8<br/>settlement token<br/>结算代币"]
  end

  MH["Merchant systems<br/>REST API key calls + webhook endpoint<br/>商家系统：REST 调用 + Webhook 接收"]

  MB --> DASH
  PB -- "pay link 支付链接" --> PAY
  OB --> AGP
  DASH -- "REST" --> INV
  PAY -- "status 状态" --> INV
  AGP -- "instruction + owner signature<br/>指令 + 主人签名" --> AGT
  INV --- DB
  IDX --- DB
  AGT --- DB
  WH --- DB
  WH -- "signed events 签名事件" --> MH

  MB -. "createInvoice, refund 开票、退款" .-> IP
  PB -. "approve exact amount + pay<br/>精确授权并付款" .-> IP
  OB -. "owner txs: deposit, limits,<br/>pause, withdraw 主人交易" .-> AV
  IDX -. "eth_getLogs" .-> IP
  IDX -. "eth_getLogs" .-> AV
  AGT -. "eth_call simulation 模拟" .-> AV
  AGT == "agentPay, agent key pays gas<br/>代理钥匙签名并付 gas" ==> AV
  AV == "pay 付款" ==> IP
  IP == "tUSD8 to merchant<br/>tUSD8 直接给商家" ==> TK
```

</details>

---

---

## English

A merchant connects an injected wallet (OKX Wallet or any EIP-1193 provider), creates an on-chain invoice, and shares `/pay/{id}`. The payer approves **tUSD8** for that amount only, then calls `pay`. Tokens move from the payer to the merchant inside that transaction. The contract does not hold balances, and the platform never takes custody of the funds.

A Java 21 / Spring Boot service polls `eth_getLogs` with confirmations and a persisted block cursor (including reorg rollback), then delivers HMAC-signed webhooks with exponential retry. The same process serves the static UI on port **8080**.

### Live deployment

| Item | Value |
| --- | --- |
| Demo | https://pay.43-167-176-164.sslip.io |
| Network | QDay Aevum Testnet |
| Chain ID | 44005 (`0xabe5`) |
| InvoicePayment | [`0x9805A9D183F908AD1B3dC192B014080240851058`](https://explorer-test.qday.info/address/0x9805A9D183F908AD1B3dC192B014080240851058) |
| Start block | 3303804 |
| tUSD8 (6 decimals) | [`0x456569838f1d43009A91ebA4263147Afd7233483`](https://explorer-test.qday.info/address/0x456569838f1d43009A91ebA4263147Afd7233483) |
| RPC | https://rpc-test.qday.info |
| Explorer | https://explorer-test.qday.info |
| Gas token | tQDAY |
| Faucet | https://faucet.qday.info/en |

Try the live paid invoice at [/pay/1](https://pay.43-167-176-164.sslip.io/pay/1) and its [receipt](https://pay.43-167-176-164.sslip.io/receipt/1). [/pay/2](https://pay.43-167-176-164.sslip.io/pay/2) is an expired invoice: its due date has passed, so the page and the contract both refuse payment. Paying any pending invoice spends testnet tUSD8 and tQDAY; use the faucet, not mainnet funds.

> **About the demo domain.** `pay.43-167-176-164.sslip.io` is a testnet demo host. Some wallets (for example OKX Wallet) may flag `sslip.io` domains as unknown or potential phishing. It is a safe testnet demo: no real funds are involved.

### Screenshots

![Overview of the merchant dashboard, pending payment, paid payment, and receipt](docs/screenshots/overview.png)

| Screen | Image |
| --- | --- |
| Merchant dashboard | [dashboard.png](docs/screenshots/dashboard.png) |
| Create invoice | [create-invoice.png](docs/screenshots/create-invoice.png) |
| Pay page (pending) | [pay-pending.png](docs/screenshots/pay-pending.png) |
| Pay page (paid) | [pay-paid.png](docs/screenshots/pay-paid.png) |
| Receipt | [receipt-paid.png](docs/screenshots/receipt-paid.png) |

The live UI is in English. The invoice rows in the dashboard screenshot are real testnet invoices, rendered from the public API (`GET /api/v1/public/invoices?merchant=…`) because a headless browser has no wallet. No new on-chain transactions were sent to capture these images.

### Architecture

```mermaid
flowchart LR
  M[Merchant wallet or REST] --> App[aevum-pay-app:8080]
  P[Payer wallet] --> App
  P -->|approve + pay| C[InvoicePayment]
  C -->|tUSD8 goes straight to the merchant| T[tUSD8]
  App -->|eth_getLogs + confirmations| C
  App --> DB[(Postgres or local H2)]
  App -->|HMAC webhook| H[Merchant system]
```

The chain is the source of truth. The database is a read model and can be rebuilt from `START_BLOCK`. A longer note is in [docs/architecture.md](docs/architecture.md).

| Part | Directory | Role |
| --- | --- | --- |
| Contract | `contracts/` | Foundry, Solidity 0.8.24, `evm_version = shanghai` |
| Backend | `backend/` | Java 21, Spring Boot 3.5, web3j 6, JPA |
| UI | `frontend/` | Static HTML + ethers.js v6, served by the backend |
| Compose | `docker-compose.yml` | `aevum-pay-app` + a small Postgres |

Invoice storage states are Pending, PartiallyPaid, Paid, Cancelled, and Refunded. Expiry is not written to storage: `statusOf()` returns Expired when `block.timestamp > dueAt`. The contract also supports partial payments, open invoices (the first payment locks the payer), `orderRef` de-duplication, merchant refunds, a fee capped at 1%, and pause (refunds still work).

Safety: Checks-Effects-Interactions, `ReentrancyGuard`, `SafeERC20`. Tests include a reentrant token and amount fuzzing. The contract rejects bare tQDAY transfers. There is no admin withdraw function, and the settlement token is fixed at construction.

### Local run

You need Foundry, JDK 21, and Maven. Dependencies download on the first run.

```bash
bash scripts/bootstrap-contracts.sh   # forge install; lib/ is not committed
bash scripts/dev-anvil.sh
```

Then open http://127.0.0.1:8080/ . The script prints three **Anvil public dev accounts** (not secrets, and not for Aevum):

- Merchant: already funded with mock tUSD8, used to create invoices and refund
- Payer: already funded with mock tUSD8, used to pay
- Deployer: already `setOperator` by the merchant; the backend uses it to create invoices

Import the matching private keys into MetaMask or OKX Wallet. When the page sees the wrong chain, it adds chainId `0x7a69` with RPC `http://127.0.0.1:8545`. Press Ctrl-C to stop Anvil and the backend.

### Tests

Headless create → approve → pay → indexer sees `Paid` → signed webhook (prints `e2e passed` on success):

```bash
bash scripts/e2e.sh
```

Or run the suites separately:

```bash
cd contracts && forge test
cd backend && mvn test
```

### Server deploy

On the 2 vCPU / 2 GB Tencent Cloud host, Caddy already owns ports 80/443 and the Docker network `private-room-net`. This project's Compose file **does not bind 80/443**.

| Container | Role |
| --- | --- |
| `aevum-pay-app` | UI + API, container port **8080**. Caddy uses `reverse_proxy aevum-pay-app:8080` |
| `aevum-pay-db` | Postgres 16, small buffers, not published to the host |

Step-by-step commands, environment variables, and keystore mounts are in [scripts/deploy-aevum.md](scripts/deploy-aevum.md). Copy `.env.example` to `.env` and keep private keys only on the server. Do not commit `.env` or a private key. This repository does not broadcast the contract for you; the live testnet address above was deployed separately.

JVM heap is about `-Xmx320m`. The app container is capped at 480 MB, the database at 192 MB.

---

## 中文

商家连接注入式钱包（OKX Wallet 或任意 EIP-1193 钱包），在链上开一张发票，然后分享 `/pay/{id}`。付款人只授权这一笔金额的 **tUSD8**，再调用 `pay`。代币在同一笔交易里从付款人转到商家。合约不留存余额，平台也保管不到这笔钱。

Java 21 / Spring Boot 服务按确认数轮询 `eth_getLogs`，游标持久化，并处理重组回退，然后用带 HMAC 签名、指数退避的 webhook 通知商家。同一个进程在 **8080** 端口提供静态页面。

### 已上线的地址

见上方英文表格。在线演示：https://pay.43-167-176-164.sslip.io 。演示视频：https://youtu.be/MPwTX8sFz2E 。合约浏览器：[InvoicePayment](https://explorer-test.qday.info/address/0x9805A9D183F908AD1B3dC192B014080240851058)。可直接打开已支付的 [/pay/1](https://pay.43-167-176-164.sslip.io/pay/1) 和 [收据](https://pay.43-167-176-164.sslip.io/receipt/1)。[/pay/2](https://pay.43-167-176-164.sslip.io/pay/2) 是一张已过期的发票：到期时间已过，页面和合约都会拒绝付款。支付任何待支付发票会花掉测试网的 tUSD8 和 tQDAY，请用水龙头领取，不要用主网资金。

> **关于演示域名。** `pay.43-167-176-164.sslip.io` 是测试网演示服务器。部分钱包（例如 OKX Wallet）可能把 `sslip.io` 域名标记为未知或疑似钓鱼网站。它是安全的测试网演示，不涉及真实资金。

### 截图

总览图和各页面截图见 [docs/screenshots](docs/screenshots) 以及上面的英文截图表。线上界面现在是英文。后台列表里的发票是测试网上已有的真实发票，通过公开 API 渲染（无头浏览器没有钱包），截图过程中没有发送新的链上交易。

### 架构

见上方 mermaid 图和 [docs/architecture.md](docs/architecture.md)。链是唯一真相，数据库是读模型，丢了可以从 `START_BLOCK` 重扫。

发票在存储里的状态是 Pending、PartiallyPaid、Paid、Cancelled、Refunded。过期不写存储：`statusOf()` 看到 `block.timestamp > dueAt` 就返回 Expired。合约还支持部分付款、开放发票（第一笔锁定付款人）、`orderRef` 去重、商家退款、不超过 1% 的手续费，以及暂停（暂停时仍可退款）。

安全上用了 Checks-Effects-Interactions、`ReentrancyGuard`、`SafeERC20`。测试包含重入代币和金额模糊测试。合约拒绝直接转入的 tQDAY。没有管理员提款函数，结算币在构造时定死。

### 本地一条命令

需要 Foundry、JDK 21、Maven。依赖第一次会下载。

```bash
bash scripts/bootstrap-contracts.sh   # forge install，lib/ 不进 git
bash scripts/dev-anvil.sh
```

然后打开 http://127.0.0.1:8080/ 。脚本会打印三个 **Anvil 公开开发账户**（不是机密，也不能用于 Aevum）：商家、付款人、部署者（已被商家 `setOperator`，后端用它代开票）。在 MetaMask / OKX 里导入对应私钥。页面发现链不对时会添加 chainId `0x7a69`，RPC 是 `http://127.0.0.1:8545`。Ctrl-C 停下 Anvil 和后端。

### 测试

```bash
bash scripts/e2e.sh          # 无界面跑通 开票 → 授权 → 支付 → 已支付 → 带签名 webhook
cd contracts && forge test
cd backend && mvn test
```

### 服务器部署

腾讯云那台 2 vCPU / 2 GB 的机器上，Caddy 已经占着 80/443 和网络 `private-room-net`。本项目的 Compose **不绑定 80/443**。逐步命令、环境变量和 keystore 挂载方式在 [scripts/deploy-aevum.md](scripts/deploy-aevum.md)。复制 `.env.example` 为 `.env`，私钥只放在服务器上，不要提交。本仓库不会替你向 Aevum 广播合约；上面的测试网地址是另行部署的。

---

## Agent payments / AI 代理支付

Live page / 页面: https://pay.43-167-176-164.sslip.io/agent · Contracts and transactions / 合约与交易: see [Deployed contracts and on-chain evidence](#deployed-contracts-and-on-chain-evidence--已部署合约与链上证据)

### Contents of this section / 本节目录

1. [Why: an AI that pays, but cannot run away with the money](#why-an-ai-that-pays-but-cannot-run-away-with-the-money--为什么ai-能付款却卷不走钱)
2. [Architecture and one payment, step by step](#architecture-and-one-payment-step-by-step--架构与一笔付款的完整流程)
3. [Deployed contracts and on-chain evidence](#deployed-contracts-and-on-chain-evidence--已部署合约与链上证据)
4. [Two kinds of authorization](#two-kinds-of-authorization--两种授权)
5. [The 11 policy checks, off-chain and on-chain](#the-11-policy-checks-off-chain-and-on-chain--11-条策略检查链下与链上)
6. [Security model and threat table](#security-model-and-threat-table--安全模型与威胁对照)
7. [Rate limits and gas protection](#rate-limits-and-gas-protection--限流与-gas-保护)
8. [Gas & sustainability roadmap](#gas--sustainability-roadmap--gas-费后续规划)
9. [Try it yourself (judges)](#try-it-yourself-judges--评委动手试)
10. [Tests](#tests--测试)
11. [Limitations and roadmap](#limitations-and-roadmap--局限与路线图)

### Why: an AI that pays, but cannot run away with the money / 为什么：AI 能付款，却卷不走钱

AI agents are starting to pay bills, renew subscriptions and settle invoices on behalf of people and companies. The obvious way to let an agent pay is to give it the user's private key, or to let a backend hold the funds. Both mean trusting the agent, the model and the server completely.

Aevum Pay takes a different approach. The user keeps a normal wallet. They deploy their own **AgentVault**, deposit tUSD8 into it, and authorize an **agent session key** with a spending policy written into the vault contract: a per-payment cap, a per-UTC-day cap, a merchant allowlist (or allow-all) and an expiry. The agent key can only call `agentPay`, and the contract checks the policy before every transfer. The AI only decides *which* invoice the user meant. *Whether* it may be paid is decided by the contract.

The existing `InvoicePayment` contract is unchanged. The vault pays invoices through the normal `InvoicePayment.pay`, so merchants, the indexer, receipts and webhooks work exactly as before.

AI 代理开始替个人和企业付账单、续订阅、结发票。最直接的做法是把用户私钥交给代理，或者让后端保管资金，这两种都要求完全信任代理、模型和服务器。

Aevum Pay 换了一种思路：用户保留自己的普通钱包，部署一个属于自己的 **AgentVault（代理金库）**，往里存 tUSD8，再授权一把**代理会话密钥**，并把消费策略写进金库合约：单笔上限、每日上限（按 UTC 日）、商户白名单（或全部允许）、到期时间。代理密钥只能调用 `agentPay`，合约在每次转账前都会检查策略。AI 只负责判断用户想付*哪张*发票，*能不能付*由合约决定。

原有 `InvoicePayment` 合约没有改动。金库通过普通的 `InvoicePayment.pay` 付发票，所以商家、索引器、收据和 webhook 都和原来一样工作。

### Architecture and one payment, step by step / 架构与一笔付款的完整流程

```mermaid
flowchart TB
  O["Vault owner wallet"] -- "personal_sign console authorization, no gas" --> UI["/agent page"]
  UI -- "instruction + owner signature" --> RL["Rate-limit filter (per IP)"]
  RL --> API["Spring Boot AgentService"]
  API -- "parse instruction" --> LLM{{"DeepSeek (deepseek-chat)"}}
  LLM -. "fallback if unavailable" .-> R["Rule-based parser"]
  API -- "open invoices" --> DB[("Postgres index")]

  O == "owner txs: deposit / setAgent / setMerchant / pause / revoke / withdraw" ==> V[("AgentVault")]
  API -- "read policy, balance, invoice" --> V
  API == "agentPay, signed by agent session key" ==> V
  V == "exact-amount approve, pay, approve 0" ==> IP[("InvoicePayment")]
  IP == "tUSD8 from vault to merchant" ==> M["Merchant"]
  V -. "AgentPaid" .-> IDX["Indexer"]
  IP -. "InvoicePaid" .-> IDX
```

```mermaid
sequenceDiagram
  autonumber
  actor U as Vault owner
  participant UI as agent page
  participant RL as Rate-limit filter
  participant API as Agent API
  participant LLM as DeepSeek
  participant V as AgentVault
  participant IP as InvoicePayment
  U->>UI: instruction, click Run agent
  UI->>U: personal_sign owner authorization, first time per session
  U-->>UI: signature
  UI->>RL: POST /api/v1/public/agent/run
  RL-->>UI: HTTP 429 if this IP is over its limit
  RL->>API: allowed
  API->>API: recover signer, read vault.owner on-chain, compare
  API-->>UI: HTTP 401 if the signer is not the owner
  API->>API: reserve per-vault and global hourly send slot, check gas floor
  API->>LLM: instruction plus known merchant names
  LLM-->>API: JSON intent with merchant, maxAmount, invoiceId, orderId
  Note over API,LLM: If the LLM fails or returns nothing usable, the rule-based parser is used
  API->>API: select the invoice, prefer one within the instruction max
  API->>V: read vault state, policy, balance, allowlist
  API->>IP: read invoice with getInvoice
  API->>API: 11-rule off-chain policy check
  API->>V: eth_call agentPay from the agent key
  API->>V: agentPay invoiceId, amount, memoHash signed by the agent key
  V->>V: on-chain re-checks of key, caps, allowlist, invoice, payer, balance
  V->>IP: forceApprove exact amount
  V->>IP: pay invoiceId, amount
  IP->>IP: tUSD8 moves from vault to merchant
  V->>IP: forceApprove 0
  V-->>API: AgentPaid event
  API-->>UI: outcome, summary and step-by-step trace with explorer links
```

**Walkthrough of one payment**

1. **Instruction.** The owner types plain English or Chinese, e.g. `pay low gas Shop's invoice up to 20 tUSD8` or `帮我付掉 low gas Shop 20 以内的发票` (max 500 characters).
2. **Per-IP rate limit.** `AgentProtectionFilter` runs before the controller. An IP over its limit gets HTTP 429 before any signature check, LLM call or chain access.
3. **Owner signature check (real runs only).** The API recovers the signer of the `personal_sign` message and compares it with `owner()` read from the vault on-chain (see [Two kinds of authorization](#two-kinds-of-authorization--两种授权)). Dry runs skip this.
4. **Send budget and gas floor (real runs only).** A slot in the per-vault and global hourly windows is reserved, and the agent key's tQDAY balance is checked. The slot is given back if no transaction is sent.
5. **LLM parse.** `LlmIntentParser` calls an OpenAI-compatible chat API (DeepSeek `deepseek-chat` on the live server) with `temperature: 0` and JSON output. The model receives the instruction and the list of known merchant names, and returns only `{merchant, maxAmount, invoiceId, orderId, note}`. It is told never to invent ids or amounts. If `AI_API_KEY` is empty, the call fails, or the answer is unusable, `RuleIntentParser` parses English and Chinese with regular expressions and known merchant names. The trace shows which parser was used (`llm:deepseek-chat` or `rules`).
6. **Invoice selection.** The service lists open invoices (Pending / PartiallyPaid) that match the intent's invoice id, merchant or order id, skips invoices that are expired or locked to another payer, and picks the first eligible one, preferring one whose remaining amount fits the instruction's maximum.
7. **11-rule off-chain policy check.** Fresh on-chain reads of the vault and the invoice feed `PolicyChecker`, an off-chain mirror of the contract's checks (table below). The amount is the invoice's remaining amount; if the instruction's maximum is lower and the invoice allows partial payment, the maximum is used.
8. **On-chain simulation.** `eth_call` of `agentPay` from the agent key. If the contract would revert, the decoded custom error is shown and nothing is sent.
9. **`agentPay` by the session key.** For a real run, the backend signs and broadcasts `agentPay(invoiceId, amount, memoHash)` with the agent key, which pays the gas. `memoHash` is `keccak256` of the UTF-8 instruction text, so each payment is linked to the instruction that caused it.
10. **On-chain re-checks.** The contract repeats every rule itself, reading the invoice directly from `InvoicePayment`. This is the layer that counts; the backend cannot bypass it.
11. **Exact-amount approve, pay, reset.** The vault calls `forceApprove(InvoicePayment, amount)` for exactly this amount, calls `InvoicePayment.pay(invoiceId, amount)`, then resets the allowance to 0. `InvoicePayment` moves the tUSD8 from the vault to the merchant and marks the invoice Paid.
12. **Events and trace.** The vault emits `AgentPaid(agent, invoiceId, merchant, amount, memoHash)` and `InvoicePayment` emits `InvoicePaid`. The indexer records both. The API waits for the receipt and returns `{outcome: paid | planned | refused | submitted | error, summary, intent, invoiceId, txHash, explorerUrl, steps[]}`, and the page renders each step.

**一笔付款的流程**

1. **下指令。** 主人输入中文或英文，例如 `pay low gas Shop's invoice up to 20 tUSD8` 或 `帮我付掉 low gas Shop 20 以内的发票`（最多 500 个字符）。
2. **按 IP 限流。** `AgentProtectionFilter` 在控制器之前执行。IP 超过上限时直接返回 HTTP 429，不会做签名校验、不会调 LLM、也不会访问链。
3. **主人签名校验（仅真实付款）。** 服务从 `personal_sign` 消息中还原签名人，与链上金库的 `owner()` 比较（见[两种授权](#two-kinds-of-authorization--两种授权)）。dry run 跳过这一步。
4. **发送额度与 gas 底线（仅真实付款）。** 预占每个金库和全局每小时窗口的一个名额，并检查代理密钥的 tQDAY 余额。如果最终没有发出交易，名额会退回。
5. **LLM 解析。** `LlmIntentParser` 调用 OpenAI 兼容的对话接口（线上服务器用的是 DeepSeek `deepseek-chat`），`temperature: 0`，要求输出 JSON。模型收到指令和已知商户名列表，只返回 `{merchant, maxAmount, invoiceId, orderId, note}`，并且被要求不要编造编号或金额。如果没配置 `AI_API_KEY`、调用失败或结果不可用，就改用 `RuleIntentParser`，它用正则和已知商户名解析中英文。执行过程里会显示用的是哪个解析器（`llm:deepseek-chat` 或 `rules`）。
6. **挑选发票。** 服务列出与意图中发票编号、商户或订单号匹配的待付发票（Pending / PartiallyPaid），跳过已过期或锁定给其他付款人的，选出第一张符合条件的，并优先选剩余金额不超过指令上限的。
7. **11 条链下策略检查。** 用链上实时读取的金库和发票数据喂给 `PolicyChecker`，它是合约检查的链下镜像（见下表）。付款金额是发票剩余未付金额；如果指令上限更低且发票允许部分付款，就用指令上限。
8. **链上模拟。** 以代理密钥身份对 `agentPay` 做 `eth_call`。如果合约会回滚，就显示解码后的自定义错误，不发交易。
9. **会话密钥发 `agentPay`。** 真实付款时，后端用代理密钥签名并广播 `agentPay(invoiceId, amount, memoHash)`，gas 由代理密钥支付。`memoHash` 是指令 UTF-8 文本的 `keccak256`，所以每笔付款都能对应到触发它的那条指令。
10. **链上再次检查。** 合约自己把每条规则再查一遍，发票信息直接从 `InvoicePayment` 读取。这一层才是最终决定，后端绕不过去。
11. **精确授权、付款、清零。** 金库对 `InvoicePayment` 做 `forceApprove(InvoicePayment, amount)`，只授权这一笔金额，调用 `InvoicePayment.pay(invoiceId, amount)`，然后把授权清零。`InvoicePayment` 把 tUSD8 从金库转给商户，并把发票标记为 Paid。
12. **事件与执行过程。** 金库发出 `AgentPaid(agent, invoiceId, merchant, amount, memoHash)`，`InvoicePayment` 发出 `InvoicePaid`，索引器记录两者。API 等交易上链后返回 `{outcome: paid | planned | refused | submitted | error, summary, intent, invoiceId, txHash, explorerUrl, steps[]}`，页面逐步展示。

**Payer rule / 付款人规则.** `InvoicePayment.pay` checks that the invoice's payer is `msg.sender`, and for agent payments `msg.sender` is the vault. An invoice the agent should pay must therefore name the **vault address** as payer, or be open (payer empty; the first payment then locks it to the vault). 代理付款时 `msg.sender` 是金库合约，所以发票的「指定付款人」要填**金库地址**，或者留空（第一笔付款后锁定为金库）。

**Your own vault / 自己的金库.** Any wallet can press *Create my own vault* on `/agent`: `AgentVaultFactory.createVault` deploys an AgentVault whose owner is always `msg.sender` (the caller pays the gas) and can authorize the platform agent key with the caller's own caps and allowlist. One agent key on the server serves every vault; each request names the vault, and only that vault's owner can instruct it. 任何钱包都能在 `/agent` 页点「Create my own vault」，通过工厂合约部署自己的金库（owner 固定为调用者、自己付 gas），并给平台代理授权自己的额度和白名单。服务器上只有一把代理钥匙，指令指定哪个金库就从哪个金库付，且只认该金库主人的签名。

### Deployed contracts and on-chain evidence / 已部署合约与链上证据

QDay Aevum Testnet, chain ID 44005.

| Item | Address / link | Notes |
| --- | --- | --- |
| InvoicePayment | [`0x9805A9D183F908AD1B3dC192B014080240851058`](https://explorer-test.qday.info/address/0x9805A9D183F908AD1B3dC192B014080240851058) | Unchanged invoice contract; the vault pays through its `pay` |
| AgentVaultFactory | [`0xd75723952bC6903F0Edd7F291a3B22D28dB46E76`](https://explorer-test.qday.info/address/0xd75723952bC6903F0Edd7F291a3B22D28dB46E76) | Verified. `createVault` deploys a vault owned by the caller. Deployed in block 5329751 |
| Demo AgentVault | [`0xcB8108fD23983C894EfD6F636503EC60bC584150`](https://explorer-test.qday.info/address/0xcB8108fD23983C894EfD6F636503EC60bC584150) | Verified. Deployed directly in block 5329754 by [deploy tx](https://explorer-test.qday.info/tx/0xa709e0d1cfc755cf4ce441d3f79095c7cad6aec3b432205a4ad8403d1669b382) |
| Demo vault owner | `0x65b55f8a662a1a44a29c58b0b0e2275fe7a58cc8` | Also the demo merchant "low gas Shop" |
| Agent session key | `0x337bF40b0a498911e2d6Ad219D29cca028f7cdFA` | Platform key shared by all vaults; signs `agentPay` and pays gas |
| tUSD8 (6 decimals) | [`0x456569838f1d43009A91ebA4263147Afd7233483`](https://explorer-test.qday.info/address/0x456569838f1d43009A91ebA4263147Afd7233483) | Settlement token |

**Demo vault policy for agent key `0x337b…cdFA`** (read on-chain from `policyOf` and `merchantAllowed`):

| Policy | Value |
| --- | --- |
| Key active | yes |
| Max per payment | 20 tUSD8 |
| Daily cap (UTC day) | 50 tUSD8 |
| Merchant allowlist | `0x65B55f8a662A1A44A29c58B0b0E2275fe7A58CC8` (low gas Shop) and `0x2fa13b080903a91CC21db04Ef4E5873FA0FA3080` (new demo merchant); allow-all is off |
| Expires | 2027-01-09 10:19 (UTC+8) |

**On-chain evidence / 链上记录**

| What happened | Transaction | Time (UTC+8) |
| --- | --- | --- |
| Owner deposited 50 tUSD8 into the demo vault | [deposit 0xe82d5828…9577](https://explorer-test.qday.info/tx/0xe82d5828ba77d14798050e363e2137b6166a6001df9199e304a81fb03c429577) | 2026-12-10 11:33 |
| Agent paid invoice #5, 15 tUSD8 (success) | [agentPay(5, 15 tUSD8) 0x445bd27a…5d44](https://explorer-test.qday.info/tx/0x445bd27a4d40dd92ce72a8d704c96536985870d96d800c8f1b3c1bae35745d44) | 2026-12-10 14:10 |
| Agent paid invoice #6, 10 tUSD8 (success) | [agentPay(6, 10 tUSD8) 0x1387b65b…4315](https://explorer-test.qday.info/tx/0x1387b65b7cb6d51553ca8720874f2019b8b8ab6c28c2e3372a802a8451734315) | 2026-12-10 14:18 |
| Agent tried invoice #4, 25 tUSD8, and the contract reverted with `OverPerPaymentCap(25000000, 20000000)` | [reverted agentPay(4, 25 tUSD8) 0xe4ea35b3…d9b2](https://explorer-test.qday.info/tx/0xe4ea35b383c8e89b613e79d630367241902a599e6fc895adfc749253c76fd9b2) | 2026-12-10 10:20 |
| New demo merchant `0x2fa1…3080` created invoice #8, 10 tUSD8, payer = demo vault | [createInvoice #8 0xf0a34295…6863](https://explorer-test.qday.info/tx/0xf0a34295ddb597e1d955051fed1143404648bb8113e04e3f8bd828f685006863) | 2026-12-10 15:28 |
| Agent paid invoice #8, 10 tUSD8, to the new demo merchant (success, block 5340051) | [agentPay(8, 10 tUSD8) 0x50446ce8…98f8](https://explorer-test.qday.info/tx/0x50446ce8a01b8c0c3d6acabedb8c452465bb294e45c45be12d015188845698f8) | 2026-12-10 15:33 |

In the successful #5 payment, the receipt shows the whole pattern in one transaction: a tUSD8 `Approval` of exactly 15 tUSD8 from the vault to InvoicePayment, the transfer of 15 tUSD8 from the vault to the merchant, `InvoicePaid` for #5, an `Approval` back to 0, and `AgentPaid`. The two successful payments used 140,162 and 120,377 gas at 1 gwei, about 0.00014 and 0.00012 tQDAY.

上表是 QDay Aevum 测试网（chain ID 44005）上的合约和地址。演示金库给代理密钥 `0x337b…cdFA` 的策略是：单笔上限 20 tUSD8、每日上限 50 tUSD8、允许的商户为 low gas Shop（`0x65b5…8cc8`）和新演示商户（`0x2fa1…3080`）、2027-01-09 10:19（UTC+8）到期。链上记录包括：主人存入 50 tUSD8；代理成功支付 #5 发票 15 tUSD8 和 #6 发票 10 tUSD8；新演示商户创建了以演示金库为付款人的 #8 发票（10 tUSD8），代理成功支付 #8；代理尝试支付 #4 发票 25 tUSD8，被合约以 `OverPerPaymentCap(25000000, 20000000)` 拒绝。#5 的交易回执在同一笔交易里依次显示：金库对 InvoicePayment 精确授权 15 tUSD8、金库向商户转 15 tUSD8、#5 的 `InvoicePaid`、授权清零、`AgentPaid`。两笔成功付款分别用了 140,162 和 120,377 gas，gas 价格 1 gwei，约 0.00014 和 0.00012 tQDAY。

### Two kinds of authorization / 两种授权

There are two different "authorizations". They are easy to confuse.

| | On-chain agent key policy | Owner console signature |
| --- | --- | --- |
| What it is | The owner writes the agent key and its policy into the vault: `setAgent(agent, maxPerPayment, dailyCap, expiresAt, allowAllMerchants)` and `setMerchant(...)`. A vault created through the factory can set them in the same transaction | A text message signed with `personal_sign` that proves to the **backend** that the person giving the instruction is the vault owner |
| Where it lives | In the `AgentVault` contract, on-chain | Only sent to the Java service; never on-chain |
| Costs gas | Yes, it is a transaction | No |
| Enforced by | The contract, on every `agentPay` | The Java service, on every real run |
| Validity | Until `expiresAt`, or until the owner calls `revokeAgent` (a `pause` stops all agent payments temporarily) | 12 hours from the `Issued` timestamp (the page reuses it from `sessionStorage` for 12 h minus 5 min) |
| Scope | One key in one vault | One message is bound to one vault address; it cannot be used for another vault |

The console message looks like this (from `GET /api/v1/public/agent/auth-message?vault=…`):

```text
Aevum Pay agent console
Authorize the AI agent to act on my instructions for this vault.
Vault: 0xcb8108fd23983c894efd6f636503ec60bc584150
Issued: 1796884723
```

How the service verifies it (`OwnerAuth`): it reads the `Vault:` line and rejects the message if it names a different vault; it reads `Issued:` and rejects it if it is more than 12 hours old or more than 120 seconds in the future; it recovers the signer from the 65-byte signature with web3j (`signedPrefixedMessageToKey`, EIP-191 personal message); then it reads `owner()` from the vault contract and requires the two addresses to match. Otherwise it returns HTTP 401, e.g. `Only the vault owner 0x… can instruct this agent`. The service never sees a private key.

这里有两种不同的「授权」，容易混淆。

| | 链上代理密钥策略 | 主人控制台签名 |
| --- | --- | --- |
| 是什么 | 主人把代理密钥及其策略写进金库：`setAgent(agent, maxPerPayment, dailyCap, expiresAt, allowAllMerchants)` 和 `setMerchant(...)`。通过工厂创建的金库可以在同一笔交易里设置好 | 用 `personal_sign` 签的一条文字消息，向**后端**证明下指令的人是金库主人 |
| 存在哪里 | 链上 `AgentVault` 合约里 | 只发给 Java 服务，不上链 |
| 是否花 gas | 是，它是一笔交易 | 否 |
| 谁来执行 | 合约，每次 `agentPay` 都检查 | Java 服务，每次真实付款都检查 |
| 有效期 | 直到 `expiresAt`，或主人调用 `revokeAgent`（`pause` 会暂时停止所有代理付款） | 从 `Issued` 时间起 12 小时（页面在 `sessionStorage` 里复用，时长为 12 小时减 5 分钟） |
| 范围 | 一个金库里的一把密钥 | 一条消息绑定一个金库地址，不能用于别的金库 |

服务的校验方式（`OwnerAuth`）：读取 `Vault:` 一行，如果写的是别的金库就拒绝；读取 `Issued:`，超过 12 小时或比当前时间晚 120 秒以上就拒绝；用 web3j 从 65 字节签名中还原签名人（`signedPrefixedMessageToKey`，EIP-191 个人消息）；再从金库合约读取 `owner()`，要求两者一致。不一致就返回 HTTP 401，例如 `Only the vault owner 0x… can instruct this agent`。服务全程接触不到私钥。

### The 11 policy checks, off-chain and on-chain / 11 条策略检查：链下与链上

The `/agent` page shows a "Policy check (off-chain)" list with up to 11 rules. Ten of them mirror a check in `AgentVault.agentPay`. One, "within your instruction", only exists off-chain: it is the maximum the owner wrote in this one instruction, and it is only listed when the instruction has a maximum. On top of that, the contract refuses a zero amount (`InvalidAmount`), and reading a non-existent invoice reverts with `InvoiceNotFound`.

| # | Off-chain rule | What is checked | On-chain counterpart in `AgentVault.agentPay` |
| --- | --- | --- | --- |
| 1 | vault not paused | The owner has not paused the vault | `whenNotPaused` → `EnforcedPause()` |
| 2 | agent key authorized | The platform agent key is configured and not revoked | `NotAgent(address)` |
| 3 | agent key not expired | `now <= expiresAt` | `AgentExpired(address,uint64)` |
| 4 | within your instruction | Amount ≤ the maximum in this instruction (only if one was given) | none, off-chain only |
| 5 | per-payment cap | Amount ≤ `maxPerPayment` | `OverPerPaymentCap(uint256,uint256)` |
| 6 | daily cap | Spent today (UTC day) + amount ≤ `dailyCap` | `OverDailyCap(uint256,uint256)` |
| 7 | merchant allowlisted | Invoice merchant is allowlisted for this key, or allow-all is on | `MerchantNotAllowed(address)` |
| 8 | invoice payable | Invoice status is Pending or PartiallyPaid (expired shows as Expired) | `InvoiceNotPayable(uint256,uint8)` |
| 9 | vault may pay this invoice | Invoice payer is empty (open) or this vault | `PayerMismatch(uint256,address)` |
| 10 | amount matches invoice | Amount > 0 and ≤ remaining; if partial payment is not allowed, amount = remaining | `Overpayment(uint256,uint256,uint256)`, `PartialNotAllowed(uint256)` |
| 11 | vault balance | Vault tUSD8 balance ≥ amount | `InsufficientVaultBalance(uint256,uint256)` |

The merchant, payer, status and amounts in rules 7 to 10 come from `InvoicePayment.getInvoice` on-chain, not from the backend's database. The off-chain list exists to give a readable reason early and to avoid wasting gas on a transaction that would revert; the contract decides.

`/agent` 页面的「Policy check (off-chain)」最多列出 11 条规则。其中 10 条对应 `AgentVault.agentPay` 里的检查。「within your instruction」只存在于链下：它是主人在这一条指令里写的上限，只有指令带了上限时才会列出。另外，合约会拒绝金额为 0（`InvalidAmount`），读取不存在的发票会以 `InvoiceNotFound` 回滚。

第 7 到 10 条用到的商户、付款人、状态和金额都来自链上的 `InvoicePayment.getInvoice`，不来自后端数据库。链下列表的作用是提前给出看得懂的原因，避免浪费 gas 发一笔注定回滚的交易；最终决定权在合约。

### Security model and threat table / 安全模型与威胁对照

Core idea: the agent key is a **scoped session key**. The contract only lets it call `agentPay`, and only within the owner's policy. Everything else (withdraw, limits, allowlist, keys, pause) is `onlyOwner`.

| Threat | What the attacker could try | What limits the damage |
| --- | --- | --- |
| Leaked agent key | Call `agentPay` directly, bypassing the backend and the owner signature | Only `agentPay` is possible: no withdraw, no limit changes. Payments must stay within the per-payment and daily caps, go to allowlisted merchants, and pay invoices that name the vault as payer or are open. The key expires. The owner can pause or revoke at any time and withdraw the balance |
| Compromised backend | Send payments the owner did not ask for | Same on-chain limits as above. The backend holds no owner key and cannot withdraw. The worst case is paying real invoices of allowlisted merchants within the caps |
| Prompt injection or LLM misread | Make the model "choose" a different merchant, a larger amount or a fake invoice | The LLM only returns an intent (merchant name, maximum, invoice id, order id). The service picks from real open invoices, and the contract reads merchant and amount from `InvoicePayment` itself. A wrong pick can at most pay a genuine invoice of an allowlisted merchant, within the caps and the instruction's maximum |
| Replayed owner signature | Reuse a captured console signature | Bound to one vault, and only valid for 12 hours. It only lets someone ask the backend to run the agent on that vault; the contract limits still apply. It is not a transaction and cannot move funds by itself |
| Spam / gas drain | Flood `/agent/run` to burn the shared agent key's tQDAY or the LLM budget | Per-IP limits before the controller; per-vault and global hourly limits on real sends; gas floor that stops real sends when the key is low; policy refusals and failed simulations send nothing and release their slot |
| Malicious or reentrant token | Reenter during the transfer | `ReentrancyGuard` on `agentPay`, `deposit` and `withdraw`; checks-effects-interactions; `SafeERC20` `forceApprove`; the allowance to InvoicePayment is reset to 0 after each payment |
| Owner locked out by a pause | Funds stuck while paused | `withdraw` is not blocked by pause |

**Owner controls / 主人可控的操作:** pause / resume (`pause`, `unpause`), revoke the key (`revokeAgent`), change caps, expiry and allowlist (`setAgent`, `setMerchant`), and withdraw anytime (`withdraw`). All of these are owner transactions from the owner's own wallet.

核心思路：代理密钥是一把**受限的会话密钥**。合约只允许它调用 `agentPay`，而且只能在主人设定的策略内。其他操作（提现、额度、白名单、密钥、暂停）都是 `onlyOwner`。

| 威胁 | 攻击者可能做什么 | 什么限制了损失 |
| --- | --- | --- |
| 代理密钥泄露 | 绕过后端和主人签名，直接调用 `agentPay` | 只能调 `agentPay`：不能提现，不能改额度。付款必须在单笔和每日上限内，付给白名单商户，且发票的付款人是金库或为开放发票。密钥会过期。主人可随时暂停或撤销，并取出余额 |
| 后端被攻破 | 发送主人没有要求的付款 | 与上一条相同的链上限制。后端不持有主人私钥，不能提现。最坏情况是在上限内支付白名单商户的真实发票 |
| 提示注入或 LLM 理解错误 | 让模型「选择」别的商户、更大的金额或伪造的发票 | LLM 只返回意图（商户名、上限、发票编号、订单号）。服务从真实的待付发票中挑选，合约自己从 `InvoicePayment` 读取商户和金额。选错最多也只是在上限和指令上限内，支付白名单商户的一张真实发票 |
| 重放主人签名 | 重复使用截获的控制台签名 | 绑定一个金库，且只在 12 小时内有效。它只能让人请求后端在该金库上运行代理，合约限制仍然生效。它不是交易，本身不能动资金 |
| 刷接口 / 消耗 gas | 大量请求 `/agent/run`，耗尽共享代理密钥的 tQDAY 或 LLM 额度 | 控制器之前的按 IP 限流；真实发送的每金库和全局每小时上限；gas 底线在密钥余额低时停止真实发送；策略拒绝和模拟失败不发交易，并退回名额 |
| 恶意或可重入代币 | 在转账过程中重入 | `agentPay`、`deposit`、`withdraw` 都有 `ReentrancyGuard`；Checks-Effects-Interactions；`SafeERC20` 的 `forceApprove`；每笔付款后对 InvoicePayment 的授权清零 |
| 暂停导致主人取不出钱 | 暂停期间资金被锁 | `withdraw` 不受暂停影响 |

**主人可控的操作：** 暂停 / 恢复（`pause`、`unpause`）、撤销密钥（`revokeAgent`）、修改额度、到期时间和白名单（`setAgent`、`setMerchant`）、随时提现（`withdraw`）。这些都是主人用自己的钱包发出的交易。

Secrets: `AGENT_PRIVATE_KEY` and `AI_API_KEY` live only in the server `.env`; they are never logged or returned. 私钥和 AI key 只在服务器 `.env` 里，不写日志、不返回。

### Rate limits and gas protection / 限流与 gas 保护

**Gas model today.** One platform agent key (`AGENT_PRIVATE_KEY`, demo `0x337b…cdFA`) signs `agentPay` for every vault and pays the gas in tQDAY. Owners never pay gas for agent payments; they only pay gas for their own owner actions (create vault, deposit, limits, pause, withdraw) and sign the console message for free. Because the key is shared, a script could spam the API to burn the agent key's gas or the DeepSeek budget. The backend therefore adds in-memory sliding-window limits (no new infrastructure; counters reset on restart). A refusal returns **HTTP 429** with `{"error", "message", "retryAfterSeconds"}` and a `Retry-After` header, and the `/agent` page shows it in an amber result box.

| Check | Default | Scope | When it runs |
| --- | --- | --- | --- |
| Per-IP, `POST /agent/run` (LLM parse, dry run or real) | 20 / minute | client IP | in a servlet filter, before the controller, the LLM and any chain call |
| Per-IP, read-only agent endpoints (`config`, `vault`, `vaults`, `payments`, `auth-message`) | 120 / minute | client IP | same filter; higher because the `/agent` page polls the vault and payments every 6 s |
| Per-vault real `agentPay` sends | 10 / hour | vault | after the owner signature is verified, before the LLM and the transaction |
| Global real `agentPay` sends from the shared agent key | 60 / hour | all vaults | same point |
| Gas floor | 0.005 tQDAY | agent key native balance | same point; refuses real sends when the agent key holds less |

Only runs that actually broadcast a transaction keep a slot in the hourly send windows; a run refused by policy or simulation gives its slot back. The client IP is the last `X-Forwarded-For` entry, which Caddy (the only ingress) appends, so a client cannot pick its own bucket with a fake header. IPv6 clients are grouped by /64.

| Variable | Default |
| --- | --- |
| `AGENT_RATE_LIMIT_ENABLED` | `true` |
| `AGENT_IP_RUN_PER_MINUTE` | `20` (0 = off) |
| `AGENT_IP_READ_PER_MINUTE` | `120` (0 = off) |
| `AGENT_VAULT_SENDS_PER_HOUR` | `10` (0 = off) |
| `AGENT_GLOBAL_SENDS_PER_HOUR` | `60` (0 = off) |
| `AGENT_MIN_GAS_BALANCE` | `0.005` tQDAY (0 = off) |

Example 429 body:

```json
{"error":"rate_limited","message":"Too many agent requests from your network (20 per minute). No AI call was made. Please retry in 42 s.","retryAfterSeconds":42}
```

*Gas roadmap.* Planned options: (1) **per-user agent keys**, each funded by its owner, so each user pays their own gas; (2) an **ERC-4337 paymaster** that sponsors gas under policy; (3) a small **tUSD8 fee** deducted from the vault per agent payment to reimburse the platform's gas.

**现在的 gas 模式。** 一台平台代理钥匙（`AGENT_PRIVATE_KEY`，演示为 `0x337b…cdFA`）为所有金库签 `agentPay` 并支付 tQDAY gas。主人不用为代理付款付 gas，只为自己的主人操作（创建金库、存款、改限额、暂停、提现）付 gas，控制台签名免费。因为钥匙是共享的，脚本可能刷接口消耗代理钥匙的 gas 或 DeepSeek 额度。后端因此加入内存滑动窗口限流（不需要新的基础设施，重启后计数清零）：每个 IP 每分钟 `POST /agent/run` 最多 20 次、只读接口最多 120 次；每个金库每小时真实付款最多 10 次；共享代理钥匙全局每小时最多 60 次；代理钥匙 tQDAY 低于 0.005 时拒绝真实付款。超限返回 HTTP 429 和可读的 JSON 提示，页面用琥珀色提示框显示；限流发生在调用 LLM 和发交易之前。只有真正广播了交易的运行才占用每小时发送窗口的名额。客户端 IP 取 `X-Forwarded-For` 的最后一项（由唯一入口 Caddy 追加），伪造请求头换不了 IP。

**gas 路线图：** 每用户一把代理钥匙（各自充值 gas）、ERC-4337 Paymaster、或每次代理付款从金库扣少量 tUSD8 手续费。

### Gas & sustainability roadmap / Gas 费后续规划

**Today / 现状.** The platform's shared agent key (`AGENT_PRIVATE_KEY`) signs `agentPay` for every vault and pays the gas of every agent payment. On the testnet this gas is free tQDAY from the faucet. On mainnet it would be a real cost for the platform, and a way for someone to burn the platform's funds by spamming payments. Already mitigated today: every agent run needs the vault owner's `personal_sign` authorization, and per-IP, per-vault and global rate limits plus a gas floor cap how many transactions the key sends (see [Rate limits and gas protection](#rate-limits-and-gas-protection--限流与-gas-保护)).

**目前：** 平台共享的代理钥匙（`AGENT_PRIVATE_KEY`）为所有金库签 `agentPay`，并支付每一笔代理付款的 gas。测试网上这些 gas 是水龙头领的免费 tQDAY。到了主网，这会变成平台的真实成本，也可能被人刷单消耗平台资金。目前已有的缓解措施：每次代理执行都需要金库主人的 `personal_sign` 授权；按 IP、按金库、全局的限流以及 gas 余额下限，限制了这把钥匙能发出的交易数量（见「限流与 gas 保护」）。

**Planned, not built yet / 规划中，尚未实现：**

1. **Per-payment service fee (primary plan).** A small service fee, deducted on-chain from the user's AgentVault in tUSD8 for each agent payment, to cover the gas the platform pays. **按笔服务费（首选方案）：** 每笔代理付款时，在链上从用户的 AgentVault 扣少量 tUSD8 服务费，用于覆盖平台垫付的 gas。
2. **Optional per-user agent keys.** Each user can use their own agent key and fund it with gas themselves. **可选的每用户代理钥匙：** 用户可以使用自己的代理钥匙，并自己充值 gas。
3. **ERC-4337 paymaster.** A paymaster sponsors the gas and charges the user in a stablecoin. **ERC-4337 Paymaster：** 由 Paymaster 代付 gas，再向用户收取稳定币。
4. **Mainnet gas budgets.** Gas budget caps and monitoring per vault, so one vault cannot drain the platform's gas. **主网 gas 预算：** 按金库设置 gas 预算上限并监控，避免单个金库耗尽平台的 gas。

### Try it yourself (judges) / 评委动手试

You need OKX Wallet (or another injected wallet) on QDay Aevum Testnet (chain ID 44005), a little tQDAY for gas and some testnet tUSD8. Use the faucet, not mainnet funds.

1. Open https://pay.43-167-176-164.sslip.io/agent and click **Connect wallet**.
2. **Vault.** Either use the demo vault `0xcB81…4150` (already loaded; its owner is `0x65b5…8cc8`), or open **Create my own vault**, check the fields (Agent key address is prefilled with the platform key `0x337b…cdFA`; Max per payment 20, Daily cap 50, Valid for 30 days by default; optionally put a merchant address in *Merchant allowlist*), and click **Create vault**. The new vault address is filled in automatically.
3. **Agent key and limits.** If the key is not configured yet, click **Save limits / add key**. Add merchants with **Allow merchant**.
4. **Fund it.** Enter an amount in *Deposit tUSD8* and click **Approve + deposit**. The wallet asks twice: first an ERC-20 `approve` of that amount to the vault, then `deposit`.
5. **Create an invoice.** Open **Merchant dashboard** (https://pay.43-167-176-164.sslip.io/), connect the merchant wallet, fill *Amount (tUSD8)* with a value within the per-payment cap, and put the **vault address** in *Payer*. Submit and confirm the transaction.
6. **Dry run.** Back on `/agent`, type e.g. `pay low gas Shop's invoice up to 20 tUSD8` (name your merchant) and click **Dry run (no payment)**. No signature, no transaction. You see the parsed intent, candidate invoices, the policy list and the on-chain simulation.
7. **Run agent.** Click **Run agent**. The first real run in a session asks for the owner console signature (no gas). The agent sends `agentPay`, waits for confirmation, and shows the transaction link. Balance and *Spent today (UTC)* update.
8. **See a refusal.** Try an invoice above the per-payment cap, e.g. `pay invoice #4` on the demo vault (25 tUSD8). The policy list marks the failed rule and no transaction is sent.

需要在 QDay Aevum 测试网（chain ID 44005）上使用 OKX Wallet（或其他注入式钱包），准备少量 tQDAY 作 gas 和一些测试网 tUSD8。请用水龙头领取，不要用主网资金。

1. 打开 https://pay.43-167-176-164.sslip.io/agent ，点 **Connect wallet**。
2. **金库。** 可以用演示金库 `0xcB81…4150`（页面默认加载，主人是 `0x65b5…8cc8`），也可以展开 **Create my own vault**，检查各项（Agent key address 已预填平台密钥 `0x337b…cdFA`；默认单笔上限 20、每日上限 50、有效期 30 天；可在 *Merchant allowlist* 填一个商户地址），再点 **Create vault**。新金库地址会自动填入。
3. **代理密钥和限额。** 如果还没配置密钥，点 **Save limits / add key**。用 **Allow merchant** 添加商户。
4. **充值。** 在 *Deposit tUSD8* 填金额，点 **Approve + deposit**。钱包会弹两次：先是向金库 `approve` 该金额，然后是 `deposit`。
5. **开票。** 打开 **Merchant dashboard**（https://pay.43-167-176-164.sslip.io/ ），连接商户钱包，*Amount (tUSD8)* 填一个不超过单笔上限的金额，*Payer* 填**金库地址**，提交并确认交易。
6. **试运行。** 回到 `/agent`，输入例如 `pay low gas Shop's invoice up to 20 tUSD8`（换成你的商户名），点 **Dry run (no payment)**。不签名、不发交易，可以看到解析出的意图、候选发票、策略列表和链上模拟。
7. **真实付款。** 点 **Run agent**。一个会话里第一次真实付款会要求主人签控制台消息（不花 gas）。代理发出 `agentPay`，等确认后显示交易链接。余额和 *Spent today (UTC)* 会更新。
8. **看一次拒绝。** 试一张超过单笔上限的发票，例如在演示金库上输入 `pay invoice #4`（25 tUSD8）。策略列表会标出未通过的规则，且不发交易。

**Agent API / 代理接口**

```bash
# plan only (no signature, no transaction)
curl -s https://pay.43-167-176-164.sslip.io/api/v1/public/agent/run \
  -H 'Content-Type: application/json' \
  -d '{"vault":"0xcB8108fD23983C894EfD6F636503EC60bC584150","instruction":"帮我付掉 low gas Shop 20 以内的发票","dryRun":true}'

# real payment: GET /api/v1/public/agent/auth-message?vault=0x… , personal_sign it with the owner wallet, then
#   POST /api/v1/public/agent/run {"vault","instruction","authMessage","authSignature"}
```

Dry-run response on the live server (2026-12-10; the only open invoice for low gas Shop was #4, 25 tUSD8, above both the instruction maximum and the per-payment cap, so it was refused and nothing was sent):

```json
{
  "outcome": "refused",
  "summary": "Refused — within your instruction: 25 > 20 tUSD8 you allowed",
  "intent": {"merchant": "low gas Shop", "maxAmount": 20, "invoiceId": null, "orderId": null,
             "parser": "llm:deepseek-chat",
             "note": "User wants to pay low gas Shop's invoice with a cap of 20 tUSD8; no invoice or order id specified."},
  "invoiceId": 4,
  "txHash": null,
  "steps": [
    {"key": "intent", "title": "Parsed intent", "status": "ok",
     "detail": "Read by the LLM (deepseek-chat): merchant=low gas Shop, max=20 tUSD8, invoice=—, order=—"},
    {"key": "candidates", "title": "Find invoices", "status": "ok", "detail": "1 match; picked invoice #4 (25 tUSD8 left)"},
    {"key": "policy", "title": "Policy check (off-chain)", "status": "fail", "detail": "Refused: 25 > 20 tUSD8 you allowed",
     "data": [
       {"rule": "vault not paused", "ok": true},
       {"rule": "agent key authorized", "ok": true},
       {"rule": "agent key not expired", "ok": true},
       {"rule": "within your instruction", "ok": false, "detail": "25 > 20 tUSD8 you allowed"},
       {"rule": "per-payment cap", "ok": false, "detail": "25 > cap 20 tUSD8"}
     ]}
  ]
}
```

(Shortened: the policy list continues with daily cap, merchant allowlisted, invoice payable, vault may pay this invoice, amount matches invoice and vault balance, all passing. / 已省略：策略列表后面还有 daily cap、merchant allowlisted、invoice payable、vault may pay this invoice、amount matches invoice、vault balance，全部通过。)

A successful real run returns `"outcome": "paid"` with the `txHash` and `explorerUrl`, plus `submitted` and `confirmed` steps.

| Method | Path | Description / 说明 |
| --- | --- | --- |
| POST | `/api/v1/public/agent/run` | Plan (`dryRun: true`) or pay. Real runs need `authMessage` + `authSignature` / 试运行或付款，真实付款需要主人签名 |
| GET | `/api/v1/public/agent/config` | Vault, factory, agent key, parser mode, `authMaxAgeSeconds` / 金库、工厂、代理密钥、解析器、签名有效期 |
| GET | `/api/v1/public/agent/auth-message?vault=` | Console message to sign / 待签名的控制台消息 |
| GET | `/api/v1/public/agent/vault?address=` | On-chain vault state: owner, paused, balance, policy, spent today / 链上金库状态 |
| GET | `/api/v1/public/agent/vaults?owner=` | Vaults from indexed `VaultCreated` of the configured factory, plus the demo vault if owned / 工厂创建的金库，加上属于该地址的演示金库 |
| GET | `/api/v1/public/agent/payments?vault=` | Indexed `AgentPaid` events / 已索引的 `AgentPaid` 事件 |

`GET /api/v1/public/agent/vault?address=0xcB8108fD23983C894EfD6F636503EC60bC584150` on 2026-12-10 returned (base units, 6 decimals):

```json
{"vault":"0xcb8108fd23983c894efd6f636503ec60bc584150","owner":"0x65b55f8a662a1a44a29c58b0b0e2275fe7a58cc8",
 "paused":false,"balance":"25000000","agent":"0x337bf40b0a498911e2d6ad219d29cca028f7cdfa","agentActive":true,
 "allowAllMerchants":false,"expiresAt":1799461141,"maxPerPayment":"20000000","dailyCap":"50000000",
 "spentToday":"25000000","remainingToday":"25000000"}
```

### Tests / 测试

| Suite | Command | Result |
| --- | --- | --- |
| Contracts (Foundry) | `cd contracts && forge test` | 48 passed, including AgentVault unit, fuzz, reentrancy and negative cases (paused, revoked, expired, over caps, merchant not allowed, payer mismatch, overpayment) |
| Backend (Maven) | `cd backend && mvn test` | 33 passed, including policy check, LLM client, rule parser, owner signature and error decoding, and rate limiter / rate-limit API tests |
| End to end | `bash scripts/e2e.sh` | Invoice flow on Anvil: create → approve → pay → indexed Paid → signed webhook |
| End to end, agent | `bash scripts/e2e-agent.sh` | Anvil: deploy → fund vault → no signature or wrong signer → 401 → agent pays → invoice Paid and `AgentPaid` indexed → over-cap refused by API and by the contract → user creates own vault via factory → cannot instruct someone else's vault |

All four run in GitHub Actions on every push and pull request (`.github/workflows/ci.yml`). Counts verified on 2026-12-10 on this branch.

四套测试都在 GitHub Actions 里对每次 push 和 pull request 运行（`.github/workflows/ci.yml`）：合约 48 个、后端 33 个全部通过，另有两套 Anvil 端到端脚本。数量于 2026-12-10 在本分支上核实。

### Limitations and roadmap / 局限与路线图

**Limitations today / 目前的局限**

- Testnet only. The shared agent key is a hot key on one server. 仅测试网，共享代理密钥是单台服务器上的热钱包。
- The owner console signature is checked by the backend, not by the contract, and can be reused for 12 hours if captured. Damage is still bounded by the on-chain policy. 主人控制台签名由后端校验而非合约，被截获后 12 小时内可重复使用，但损失仍受链上策略限制。
- The "within your instruction" maximum is off-chain only. 指令里的上限只在链下检查。
- The invoice payer must be the vault (or open). A payer has to know the vault address when the merchant creates the invoice. 发票付款人必须是金库（或留空），商户开票时付款人需要知道金库地址。
- One instruction pays one invoice. There is no scheduling or recurring payments yet. 一条指令只付一张发票，暂不支持定时或周期性付款。
- Rate-limit counters are in memory and reset on restart. 限流计数在内存中，重启后清零。
- In the demo, the vault owner and the merchant "low gas Shop" are the same address `0x65b5…8cc8`. 演示中金库主人和商户 low gas Shop 是同一个地址 `0x65b5…8cc8`。

**Roadmap / 路线图**

- Per-user agent keys, an ERC-4337 paymaster, or a small tUSD8 fee per agent payment, so the platform does not pay every user's gas (see [Rate limits and gas protection](#rate-limits-and-gas-protection--限流与-gas-保护)). 每用户代理密钥、ERC-4337 Paymaster 或每次代理付款的少量 tUSD8 手续费，让平台不必替每个用户付 gas。
- Bind the owner's signature to the specific instruction (and a nonce), so a captured signature cannot authorize a different instruction. 把主人签名绑定到具体指令（加 nonce），截获的签名就不能授权别的指令。
- Scheduled and recurring payments, and paying several invoices in one instruction. 定时、周期性付款，以及一条指令支付多张发票。
- Demo with an independent merchant address, separate from the vault owner. 用独立于金库主人的商户地址做演示。

**Env vars / 环境变量**

| Variable | Purpose / 作用 |
| --- | --- |
| `AGENT_VAULT_ADDRESS` | Vault the `/agent` page opens by default / 默认金库 |
| `AGENT_FACTORY_ADDRESS` | AgentVaultFactory for "Create vault" / 工厂合约 |
| `AGENT_PRIVATE_KEY` | Agent session key (needs a little tQDAY for gas) / 代理会话密钥 |
| `AGENT_START_BLOCK` | First block to index `AgentPaid` / 索引起点 |
| `AI_API_KEY` | OpenAI-compatible key; empty → rule-based parser / 为空则用规则解析 |
| `AI_BASE_URL` | e.g. `https://api.deepseek.com` or `https://dashscope.aliyuncs.com/compatible-mode/v1` |
| `AI_MODEL` | e.g. `deepseek-chat`, `qwen-plus` |

Rate-limit variables are listed in [Rate limits and gas protection](#rate-limits-and-gas-protection--限流与-gas-保护). 限流相关变量见上一节「限流与 gas 保护」。

Deploy / 部署: `forge script script/DeployAgent.s.sol --rpc-url aevum_testnet --broadcast` with `DEPLOYER_PRIVATE_KEY`, `INVOICE_PAYMENT`, and optionally `VAULT_OWNER AGENT_ADDRESS MAX_PER_PAYMENT DAILY_CAP EXPIRY_DAYS ALLOW_MERCHANT` for a ready demo vault.

## HTTP API

Merchant endpoints require `X-Api-Key`. Registration signs the message from `/api/v1/auth/nonce` with `personal_sign`.

商家接口要带 `X-Api-Key`。注册时用钱包对 `/api/v1/auth/nonce` 返回的原文做 `personal_sign`。

| Method | Path | Description / 说明 |
| --- | --- | --- |
| GET | `/api/v1/public/config` | Chain, contract, token, operator address / 链、合约、代币、操作员地址 |
| GET | `/api/v1/public/sync` | Indexer cursor and lag / 索引游标和落后块数 |
| GET | `/api/v1/public/invoices?merchant=0x…` | Public invoice list for a merchant / 某商家的公开发票列表 |
| GET | `/api/v1/public/invoices/{chainId}` | Pay-page payload; overlays `getInvoice` when RPC is up / 支付页数据，能连上 RPC 时用链上结果覆盖 |
| GET | `/api/v1/public/invoices/{chainId}/receipt` | Receipt JSON / 收据 JSON |
| POST | `/api/v1/merchants` | Register; returns a one-time API key and webhook secret / 注册，返回一次性 API Key 和 webhook secret |
| POST | `/api/v1/invoices` | Operator-created invoice. Optional `Idempotency-Key`. Amount is the integer string in tUSD8 base units / 代开票。金额是 tUSD8 最小单位的整数字符串 |
| GET | `/api/v1/invoices` | Current merchant's invoices, filterable by `status`, `from`, `to` / 当前商家的发票 |
| GET | `/api/v1/invoices/export` | CSV |
| POST | `/api/v1/invoices/{localId}/cancel` | Operator cancels an unpaid invoice / 操作员取消未收款发票 |
| POST | `/api/v1/webhooks/{id}/retry` | Re-queue a DEAD or failed webhook / 把失败通知重新排队 |
| GET | `/actuator/health` | Health check / 健康检查 |

Refunds must be signed by the merchant's wallet, so they happen on the page, not through this API. 退款必须商家钱包出钱，所以在页面上签名，不走这个 API。

`orderRef` is `keccak256(UTF-8 order id)`, matching `ethers.keccak256(ethers.toUtf8Bytes(orderId))` in the UI. An empty order id is `bytes32(0)` and is not de-duplicated on chain. 空订单号对应 `bytes32(0)`，链上不去重。

Webhook body / webhook 体例：

```json
{
  "id": "evt_1",
  "type": "invoice.paid",
  "invoiceId": 1,
  "orderId": "ORD-1",
  "amount": "1000000",
  "totalPaid": "1000000",
  "txHash": "0x…",
  "blockNumber": 12
}
```

Verify by concatenating the `t` header value, a `.`, and the raw body, then comparing HMAC-SHA256 with `v1`. Drop the message if the timestamp is too far off, to prevent replay. 校验时把 header 里的 `t` 和原始 body 用 `.` 拼起来做 HMAC-SHA256，再和 `v1` 比较。时间戳偏离太大就丢掉，避免重放。

## Pages / 页面

- `/` merchant dashboard: connect a wallet, create an invoice, copy the pay link, show a QR code, authorize the operator, register for an API key, refund. If the connected address is the contract owner, pause and fee controls are also shown.
  商家后台：连接钱包、开票、复制支付链接、二维码、授权操作员、注册 API、退款。连接地址是合约 owner 时还可以暂停和设置手续费。
- `/pay/{id}` pay page: balance, approve the exact amount, pay, and decode errors (expired, wrong payer, overpay, user rejected the signature).
  付款页：余额、授权本次金额、支付、错误解码。
- `/agent` AI agent console: lists your own vaults (indexed `VaultCreated`), vault setup (create via factory, fund, limits, keys, allowlist, pause, withdraw), instruction box, live trace, spent-today vs daily cap.
  AI 代理控制台：金库设置、指令输入、实时执行过程、今日已花/每日上限。
- `/receipt/{id}` receipt: fields, explorer link, and how to re-check the contract yourself.
  收据：字段、交易链接、如何自己到浏览器核对。

## Environment variables / 环境变量

Names follow `.env.example`. Common ones / 名字以 `.env.example` 为准。常用的一组：

| Variable | Purpose / 作用 |
| --- | --- |
| `AEVUM_RPC_URL` | RPC used by the backend / 后端用的 RPC |
| `AEVUM_PUBLIC_RPC_URL` | RPC used by the browser wallet; empty means the same as above / 浏览器钱包用的 RPC，空则与上面相同 |
| `AEVUM_CHAIN_ID` | 44005; local Anvil scripts set 31337 / 本地 Anvil 脚本会改成 31337 |
| `CONTRACT_ADDRESS` | Deployed InvoicePayment |
| `TUSD8_ADDRESS` | Official tUSD8, or a local mock / 官方 tUSD8，或本地 mock |
| `START_BLOCK` | Indexer start block / 索引起点，填部署区块 |
| `EXPLORER_URL` | Prefix for transaction links / 交易链接前缀 |
| `CHAIN_CONFIRMATIONS` | 2 on testnet, 0 on Anvil / 测试网建议 2，Anvil 用 0 |
| `AEVUM_OPERATOR_PRIVATE_KEY` | Operator key; may be empty, in which case the backend cannot send transactions / 操作员私钥。可空，空则不能代发交易 |
| `AEVUM_OPERATOR_KEYSTORE` | Encrypted keystore path; alternative to the raw key / 加密 keystore 路径，和上面二选一 |
| `AEVUM_OPERATOR_KEYSTORE_PASSWORD` | Keystore password / keystore 口令 |
| `DEPLOYER_PRIVATE_KEY` | Only for `forge script`; the backend does not read it / 只给 `forge script` 用，后端不读 |
| `POSTGRES_PASSWORD` | Required by Compose / Compose 必填 |
| `PUBLIC_BASE_URL` | Used to build pay links, e.g. `https://pay.example.com` / 拼支付链接 |
| `DATABASE_URL` | Defaults to Compose Postgres; local scripts switch to a file-backed H2 / 默认指向 Compose 里的 Postgres。本地脚本改成 H2 文件库 |

## Third-party components / 第三方组件

| Component / 组件 | Version / 版本 | License / 许可证 | Used for / 用途 |
|---|---|---|---|
| [ethers.js](https://github.com/ethers-io/ethers.js) | 6.13.5 (vendored in `frontend/vendor/`) | MIT | Wallet connection and contract calls in the UI / 前端连接钱包、调用合约 |
| [QRCode.js](https://github.com/davidshimjs/qrcodejs) | vendored in `frontend/vendor/` | MIT | Pay-link QR codes / 支付链接二维码 |
| [OpenZeppelin Contracts](https://github.com/OpenZeppelin/openzeppelin-contracts) | 5.2.0 (installed by `scripts/bootstrap-contracts.sh`, not committed) | MIT | SafeERC20, ReentrancyGuard, Pausable / 安全转账、防重入、暂停 |
| [forge-std](https://github.com/foundry-rs/forge-std) | installed by `scripts/bootstrap-contracts.sh`, not committed | MIT / Apache-2.0 | Contract tests and deploy scripts / 合约测试与部署脚本 |
| [Spring Boot](https://spring.io/projects/spring-boot) | 3.5.16 | Apache-2.0 | Backend API / 后端 API |
| [web3j](https://github.com/LFDT-web3j/web3j) | 6.1.0 | Apache-2.0 | Backend chain access and indexer / 后端链上调用与索引 |
| [PostgreSQL](https://www.postgresql.org/) / [H2](https://h2database.com/) | via Maven / Compose | PostgreSQL / MPL-2.0, EPL-1.0 | Invoice index storage / 发票索引存储 |

## License / 许可证

[MIT](LICENSE).
