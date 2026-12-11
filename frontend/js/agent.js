/* Agent console. The browser signs owner actions with the wallet; the backend agent signs agentPay with its own scoped key. */
const VAULT_ABI = [
  "function owner() view returns (address)",
  "function paused() view returns (bool)",
  "function balance() view returns (uint256)",
  "function deposit(uint256 amount)",
  "function withdraw(address to, uint256 amount)",
  "function setAgent(address agent, uint128 maxPerPayment, uint128 dailyCap, uint64 expiresAt, bool allowAllMerchants)",
  "function setMerchant(address agent, address merchant, bool allowed)",
  "function revokeAgent(address agent)",
  "function pause()",
  "function unpause()",
  "function merchantAllowed(address agent, address merchant) view returns (bool)",
  "error NotOwner()", "error InvalidPolicy()", "error ZeroAddress()", "error InvalidAmount()", "error EnforcedPause()", "error ExpectedPause()"
];
const FACTORY_ABI = [
  "function createVault(address initialAgent, uint128 maxPerPayment, uint128 dailyCap, uint64 expiresAt, bool allowAllMerchants, address[] merchants) returns (address)",
  "event VaultCreated(address indexed owner, address indexed vault)"
];
const EXAMPLES = [
  "pay low gas Shop's invoice up to 20 tUSD8",
  "帮我付掉 low gas Shop 20 以内的发票",
  "pay invoice #{id}"
];

const st = { cfg: null, agentCfg: null, session: null, vault: "", info: null, merchants: [] };
const $ = (id) => document.getElementById(id);
const D = 6;

function banner(text, kind) {
  const n = $("banner");
  n.className = "banner " + (kind || "");
  n.textContent = text;
  n.hidden = !text;
}
const guard = (fn) => () => Promise.resolve(fn()).catch((e) => banner(Aevum.explain(e, new ethers.Interface(VAULT_ABI)), "error"));
const fmt = (base) => Aevum.formatAmount(base || 0, D);

async function boot() {
  st.cfg = await Aevum.config();
  st.agentCfg = await (await fetch("/api/v1/public/agent/config")).json();
  $("network").textContent = st.cfg.networkName + " · " + st.cfg.chainId;
  $("parser").textContent = st.agentCfg.parser.startsWith("llm:") ? "AI · " + st.agentCfg.parser.slice(4) : "Rules (no AI key)";
  $("agent-label").textContent = st.agentCfg.agentAddress || "not configured";
  $("key").value = st.agentCfg.agentAddress || "";
  const q = new URLSearchParams(location.search).get("vault");
  $("vault").value = q || localStorage.getItem("aevum.vault") || st.agentCfg.vaultAddress || "";
  $("examples").replaceChildren(...EXAMPLES.map((t) => {
    const b = document.createElement("button");
    b.type = "button"; b.className = "chip"; b.textContent = t.replace("{id}", "…");
    b.onclick = () => { $("instruction").value = t.replace("{id}", st.lastOpenId || "1"); };
    return b;
  }));
  $("instruction").value = EXAMPLES[0];
  $("connect").onclick = guard(onConnect);
  $("load").onclick = guard(loadVault);
  $("run").onclick = guard(() => run(false));
  $("dry").onclick = guard(() => run(true));
  $("deposit").onclick = guard(onDeposit);
  $("withdraw").onclick = guard(onWithdraw);
  $("pause").onclick = guard(() => ownerTx("pause", []));
  $("unpause").onclick = guard(() => ownerTx("unpause", []));
  $("set-agent").onclick = guard(onSetAgent);
  $("revoke").onclick = guard(() => ownerTx("revokeAgent", [$("key").value.trim()]));
  $("allow").onclick = guard(() => ownerTx("setMerchant", [$("key").value.trim(), $("merchant").value.trim(), true]));
  $("disallow").onclick = guard(() => ownerTx("setMerchant", [$("key").value.trim(), $("merchant").value.trim(), false]));
  $("create").onclick = guard(onCreate);
  if ($("vault").value) await loadVault();
  setInterval(() => { if (st.vault) loadVault(true).catch(() => {}); }, 6000);
}

async function onConnect() {
  banner("");
  st.session = await Aevum.connect();
  $("account").textContent = st.session.address;
  $("connect").textContent = "Connected";
  renderOwner();
  await loadMyVaults();
}

async function loadMyVaults(select) {
  if (!st.session) return;
  const list = await (await fetch("/api/v1/public/agent/vaults?owner=" + st.session.address)).json();
  const sel = $("my-vaults");
  $("my-vaults-row").hidden = !list.length;
  sel.replaceChildren(...list.map((v) => {
    const o = document.createElement("option");
    o.value = v.vault; o.textContent = v.vault + (v.source === "demo" ? " (demo)" : "");
    return o;
  }));
  sel.onchange = () => { $("vault").value = sel.value; loadVault().catch((e) => banner(e.message, "error")); };
  const target = select || (st.info && st.info.owner.toLowerCase() === st.session.address.toLowerCase() ? st.vault : null);
  if (target && list.some((v) => v.vault === target.toLowerCase())) sel.value = target.toLowerCase();
  else if (list.length && (!st.info || st.info.owner.toLowerCase() !== st.session.address.toLowerCase())) {
    sel.value = list[0].vault; $("vault").value = list[0].vault; await loadVault();
  }
}

async function loadVault(quiet) {
  const v = $("vault").value.trim();
  if (!/^0x[0-9a-fA-F]{40}$/.test(v)) { if (!quiet) banner("Enter a vault address", "error"); return; }
  const r = await fetch("/api/v1/public/agent/vault?address=" + v);
  const info = await r.json();
  if (!r.ok) throw new Error(info.message || "Could not read the vault");
  st.vault = v.toLowerCase(); st.info = info;
  localStorage.setItem("aevum.vault", st.vault);
  $("vault-label").textContent = Aevum.short(st.vault);
  $("v-balance").textContent = fmt(info.balance) + " tUSD8";
  const expired = Date.now() / 1000 > info.expiresAt;
  $("v-status").textContent = info.paused ? "Paused" : !info.agentActive ? "Key revoked" : expired ? "Key expired" : "Active";
  $("v-status").className = info.paused || !info.agentActive || expired ? "bad" : "good";
  $("v-per").textContent = fmt(info.maxPerPayment) + " tUSD8";
  $("v-exp").textContent = info.expiresAt ? new Date(info.expiresAt * 1000).toLocaleDateString() : "—";
  $("v-spent").textContent = fmt(info.spentToday) + " / " + fmt(info.dailyCap) + " tUSD8";
  const cap = BigInt(info.dailyCap || 0), spent = BigInt(info.spentToday || 0);
  const pct = cap > 0n ? Number((spent * 1000n) / cap) / 10 : 0;
  $("v-bar").style.width = Math.min(100, pct) + "%";
  $("v-bar").className = pct >= 100 ? "full" : pct >= 70 ? "warn" : "";
  $("v-owner").textContent = info.owner;
  $("v-merchants").textContent = info.allowAllMerchants ? "all allowed" : "allowlist";
  if (!quiet) {
    $("per").value = fmt(info.maxPerPayment); $("daily").value = fmt(info.dailyCap);
    $("allow-all").checked = !!info.allowAllMerchants;
  }
  renderOwner();
  await loadPayments();
}

function renderOwner() {
  const isOwner = st.session && st.info && st.session.address.toLowerCase() === st.info.owner.toLowerCase();
  $("owner-panel").classList.toggle("locked", !isOwner);
  $("owner-panel").title = isOwner ? "" : "Connect the owner wallet to change the vault";
}

async function loadPayments() {
  const rows = await (await fetch("/api/v1/public/agent/payments?vault=" + st.vault)).json();
  const body = $("payments");
  if (!rows.length) { body.innerHTML = '<tr><td colspan="4">No agent payments yet.</td></tr>'; return; }
  body.replaceChildren(...rows.map((p) => {
    const tr = document.createElement("tr");
    tr.innerHTML = `<td><a href="/receipt/${p.invoiceId}">#${p.invoiceId}</a></td><td>${fmt(p.amount)} tUSD8</td><td class="mono">${Aevum.short(p.merchant)}</td><td></td>`;
    Aevum.renderTx(tr.lastChild, st.cfg, p.txHash);
    return tr;
  }));
}

async function vaultContract() {
  if (!st.session) await onConnect();
  if (!st.vault) throw new Error("Load a vault first");
  return new ethers.Contract(st.vault, VAULT_ABI, st.session.signer);
}

async function ownerTx(name, args) {
  const c = await vaultContract();
  banner("Confirm in your wallet…");
  const tx = await c[name](...args);
  Aevum.renderTx($("tx"), st.cfg, tx.hash, name);
  await tx.wait();
  banner(name + " confirmed", "ok");
  await loadVault(true);
}

async function onDeposit() {
  const amount = Aevum.parseAmount($("dep-amt").value, D);
  const c = await vaultContract();
  const token = new ethers.Contract(st.cfg.tokenAddress, ["function approve(address,uint256) returns (bool)", "function allowance(address,address) view returns (uint256)"], st.session.signer);
  if ((await token.allowance(st.session.address, st.vault)) < amount) {
    banner("Step 1/2: approve " + fmt(amount) + " tUSD8 to the vault…");
    const a = await token.approve(st.vault, amount);
    Aevum.renderTx($("tx"), st.cfg, a.hash, "approve");
    await a.wait();
  }
  banner("Step 2/2: deposit…");
  const tx = await c.deposit(amount);
  Aevum.renderTx($("tx"), st.cfg, tx.hash, "deposit");
  await tx.wait();
  banner("Deposited " + fmt(amount) + " tUSD8", "ok");
  await loadVault(true);
}

async function onWithdraw() {
  const text = $("wd-amt").value.trim();
  const amount = text ? Aevum.parseAmount(text, D) : BigInt(st.info.balance);
  if (amount <= 0n) throw new Error("Nothing to withdraw");
  await ownerTx("withdraw", [st.session ? st.session.address : (await onConnect(), st.session.address), amount]);
}

function limits() {
  const per = Aevum.parseAmount($("per").value, D), daily = Aevum.parseAmount($("daily").value, D);
  const days = Math.max(1, parseInt($("days").value || "30", 10));
  const exp = BigInt(Math.floor(Date.now() / 1000) + days * 86400);
  return { per, daily, exp, all: $("allow-all").checked };
}

async function onSetAgent() {
  const l = limits();
  await ownerTx("setAgent", [$("key").value.trim(), l.per, l.daily, l.exp, l.all]);
}

async function onCreate() {
  if (!st.agentCfg.factoryAddress) throw new Error("AGENT_FACTORY_ADDRESS is not configured");
  if (!st.session) await onConnect();
  const l = limits();
  const m = $("merchant").value.trim();
  const f = new ethers.Contract(st.agentCfg.factoryAddress, FACTORY_ABI, st.session.signer);
  banner("Confirm vault creation in your wallet…");
  const tx = await f.createVault($("key").value.trim(), l.per, l.daily, l.exp, l.all, m ? [m] : []);
  Aevum.renderTx($("tx"), st.cfg, tx.hash, "createVault");
  const rc = await tx.wait();
  const ev = rc.logs.map((x) => { try { return f.interface.parseLog(x); } catch (_) { return null; } }).find((x) => x && x.name === "VaultCreated");
  $("vault").value = ev.args.vault;
  banner("Vault created: " + ev.args.vault + ". Deposit tUSD8 to fund it.", "ok");
  await loadVault();
  setTimeout(() => loadMyVaults(ev.args.vault).catch(() => {}), 8000);
}

async function ownerAuth() {
  const key = "aevum.auth." + st.vault;
  const cached = JSON.parse(sessionStorage.getItem(key) || "null");
  const maxAge = (st.agentCfg.authMaxAgeSeconds || 3600) - 300;
  if (cached && Date.now() / 1000 - cached.issued < maxAge) return cached;
  if (!st.session) await onConnect();
  const { message } = await (await fetch("/api/v1/public/agent/auth-message?vault=" + st.vault)).json();
  banner("Sign the one-time authorization in your wallet (no gas)…");
  const signature = await st.session.signer.signMessage(message);
  const issued = parseInt(message.match(/Issued: (\d+)/)[1], 10);
  const auth = { message, signature, issued };
  sessionStorage.setItem(key, JSON.stringify(auth));
  return auth;
}

const ICON = { ok: "✓", fail: "✕", info: "•" };

function renderSteps(steps) {
  $("trace").replaceChildren(...steps.map((s) => {
    const li = document.createElement("li");
    li.className = "step " + s.status;
    const head = document.createElement("div");
    head.className = "step-head";
    head.innerHTML = `<span class="dot">${ICON[s.status] || "•"}</span><strong></strong>`;
    head.querySelector("strong").textContent = s.title;
    const p = document.createElement("div");
    p.className = "step-detail"; p.textContent = s.detail || "";
    li.append(head, p);
    if (s.data && s.data.txHash) {
      const t = document.createElement("div"); t.className = "step-detail";
      Aevum.renderTx(t, st.cfg, s.data.txHash, "tx");
      li.append(t);
    }
    if (Array.isArray(s.data) && s.data.length && s.key === "policy") {
      const ul = document.createElement("ul"); ul.className = "rules";
      s.data.forEach((c) => { const i = document.createElement("li"); i.className = c.ok ? "ok" : "fail"; i.textContent = (c.ok ? "✓ " : "✕ ") + c.rule + " — " + c.detail; ul.append(i); });
      li.append(ul);
    }
    if (Array.isArray(s.data) && s.data.length && s.key === "candidates") {
      const ul = document.createElement("ul"); ul.className = "rules";
      s.data.forEach((c) => { const i = document.createElement("li"); i.className = c.eligible ? "ok" : "fail"; i.textContent = `#${c.invoiceId} · ${c.merchant} · ${c.remaining} tUSD8 · payer ${c.payer === "open" ? "open" : Aevum.short(c.payer)}` + (c.skip ? " — " + c.skip : ""); ul.append(i); });
      li.append(ul);
    }
    return li;
  }));
}

async function run(dryRun) {
  banner("");
  if (!st.vault) await loadVault();
  const instruction = $("instruction").value.trim();
  if (!instruction) throw new Error("Type an instruction");
  const body = { instruction, vault: st.vault, dryRun };
  if (!dryRun) {
    const a = await ownerAuth();
    body.authMessage = a.message; body.authSignature = a.signature;
  }
  $("run").disabled = $("dry").disabled = true;
  $("result").hidden = false; $("result").className = "result info";
  $("result").textContent = dryRun ? "Planning…" : "Agent is working: parsing, checking policy, signing…";
  $("trace").replaceChildren();
  try {
    const r = await fetch("/api/v1/public/agent/run", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
    const out = await r.json();
    if (r.status === 401) sessionStorage.removeItem("aevum.auth." + st.vault);
    if (r.status === 429) {
      // Rate limit / gas protection: nothing was parsed by the AI and no transaction was sent.
      $("result").className = "result warn";
      $("result").textContent = "⏳ " + (out.message || "Too many requests. Please try again later.");
      return;
    }
    if (!r.ok) throw new Error(out.message || "Agent request failed");
    $("result").className = "result " + ({ paid: "ok", planned: "info", submitted: "info" }[out.outcome] || "bad");
    $("result").textContent = out.summary;
    renderSteps(out.steps || []);
    if (out.invoiceId) st.lastOpenId = out.invoiceId;
  } finally {
    $("run").disabled = $("dry").disabled = false;
    banner("");
    loadVault(true).catch(() => {});
  }
}

boot().catch((e) => banner(e.message, "error"));
