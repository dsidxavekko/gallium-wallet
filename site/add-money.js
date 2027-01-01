// The "Add money from another network" page. The person's other wallet signs; this page only prepares two transactions
// (approve exactly the amount, then burn it for the same USDC on Arc) and watches Circle's status.
"use strict";
(() => {
  const $ = (id) => document.getElementById(id);
  // After the #, so the address never reaches the web server: add-money.html#to=0x…&net=testnet
  const opened = new URLSearchParams(location.hash.slice(1));
  const net = opened.get("net") === "testnet" ? "testnet" : "mainnet";
  const chains = Cctp.CHAINS[net];
  const messenger = Cctp.MESSENGER[net];
  const MINIMUM = 1000000n; // 1 USDC: less is mostly fee

  /** Something to tell the person, in plain words. */
  class Problem extends Error {}

  const wallets = [];
  let plan = null; // what the summary shows, and exactly what is signed

  // --- Other wallets in this browser (EIP-6963, or the old window.ethereum) ---

  window.addEventListener("eip6963:announceProvider", (event) => {
    const { info, provider } = event.detail || {};
    if (!provider || wallets.some((w) => w.provider === provider)) return;
    wallets.push({ name: String((info && info.name) || "Wallet").slice(0, 40), provider });
    $("wallet").append(new Option(wallets[wallets.length - 1].name, String(wallets.length - 1)));
    $("wallet-row").hidden = wallets.length < 2;
  });
  window.dispatchEvent(new Event("eip6963:requestProvider"));

  const chosenWallet = () => (wallets.length ? wallets[Number($("wallet").value)].provider : window.ethereum);

  // --- Small helpers ---

  const pause = (ms) => new Promise((done) => setTimeout(done, ms));
  const hex = (number) => "0x" + number.toString(16);
  const grouped = (address) => "0x" + address.slice(2).match(/.{4}/g).join(" ");

  function say(id, text) {
    $(id).textContent = text;
    $(id).hidden = !text;
  }

  function show(section) {
    for (const id of ["form", "summary", "progress"]) $(id).hidden = id !== section;
  }

  function explain(error) {
    if (error instanceof Problem) return error.message;
    if (error && error.code === 4001) return "You said no in your other wallet. Nothing was moved.";
    if (error && error.code === -32002) return "Your other wallet is already waiting for your answer. Open it.";
    return "That didn't work. Check your connection and your other wallet, then try again.";
  }

  async function read(provider, to, data) {
    const result = await provider.request({ method: "eth_call", params: [{ to, data }, "latest"] });
    if (!/^0x[0-9a-fA-F]{64}$/.test(result)) throw new Problem("Your other wallet gave an unexpected answer. Nothing was moved.");
    return BigInt(result);
  }

  async function circleFee(chain) {
    try {
      const url = `${Cctp.IRIS[net]}/v2/burn/USDC/fees/${chain.domain}/${Cctp.ARC_DOMAIN}?forward=true`;
      const response = await fetch(url, { cache: "no-store" });
      if (!response.ok) throw new Error("fee");
      return Cctp.forwardFee(await response.json());
    } catch {
      throw new Problem("Circle's fee couldn't be read, so nothing can be moved now. Try again in a few minutes.");
    }
  }

  async function useChain(provider, chain) {
    const current = await provider.request({ method: "eth_chainId" });
    if (Number(current) === chain.chainId) return;
    try {
      await provider.request({ method: "wallet_switchEthereumChain", params: [{ chainId: hex(chain.chainId) }] });
    } catch (error) {
      if (error && error.code === 4902) throw new Problem(`Add ${chain.name} to your other wallet first, then try again.`);
      throw error;
    }
    if (Number(await provider.request({ method: "eth_chainId" })) !== chain.chainId) {
      throw new Problem(`Switch your other wallet to ${chain.name}, then try again.`);
    }
  }

  // --- Step 1: the form ---

  async function prepare() {
    const to = $("to").value.trim();
    const verdict = Cctp.checkAddress(to);
    if (verdict === "typo") throw new Problem("This address has a typo. Copy it again from Receive in Gallium.");
    if (verdict !== "ok") throw new Problem("This isn't an address. Copy it from Receive in Gallium.");
    const amount = Cctp.parseAmount($("amount").value);
    if (amount === null) throw new Problem("Type an amount, like 25 or 25.50.");
    if (amount < MINIMUM) throw new Problem("Move at least 1 USDC.");
    const provider = chosenWallet();
    if (!provider) throw new Problem("No other wallet was found in this browser. On a phone, open this page in your wallet's built-in browser.");

    const chain = chains[Number($("from").value)];
    const owner = (await provider.request({ method: "eth_requestAccounts" }))[0];
    if (!/^0x[0-9a-fA-F]{40}$/.test(owner || "")) throw new Problem("Your other wallet didn't share an address.");
    await useChain(provider, chain);
    const balance = await read(provider, chain.usdc, Cctp.balanceData(owner));
    if (balance < amount) throw new Problem(`There is only ${Cctp.formatAmount(balance)} USDC in your other wallet on ${chain.name}.`);
    const fee = (await circleFee(chain)).pay;
    if (fee >= amount) throw new Problem("The fee is more than this amount.");
    return { provider, chain, owner, to, amount, fee };
  }

  $("form").addEventListener("submit", async (event) => {
    event.preventDefault();
    say("error", "");
    $("review").disabled = true;
    try {
      plan = await prepare();
      $("s-from").textContent = `${plan.chain.name}, ${grouped(plan.owner)}`;
      $("s-to").textContent = grouped(plan.to);
      $("s-amount").textContent = `${Cctp.formatAmount(plan.amount)} USDC`;
      $("s-fee").textContent = `${Cctp.formatAmount(plan.fee)} USDC`;
      $("s-get").textContent = `${Cctp.formatAmount(plan.amount - plan.fee)} USDC`;
      $("checked").checked = false;
      $("go").disabled = true;
      say("s-error", "");
      show("summary");
    } catch (error) {
      say("error", explain(error));
    } finally {
      $("review").disabled = false;
    }
  });

  $("checked").addEventListener("change", () => { $("go").disabled = !$("checked").checked; });
  $("back").addEventListener("click", () => show("form"));

  // --- Step 2: approve, then burn ---

  function progress(title, text) {
    $("p-title").textContent = title;
    $("p-text").textContent = text;
    show("progress");
  }

  /** Waits for a block. A lost connection is not an answer, so it keeps asking. */
  async function landed(provider, hash) {
    for (;;) {
      const receipt = await provider.request({ method: "eth_getTransactionReceipt", params: [hash] }).catch(() => null);
      if (receipt) return Number(receipt.status) === 1;
      await pause(3000);
    }
  }

  async function stillTheSame({ provider, chain, owner }) {
    const accounts = await provider.request({ method: "eth_accounts" });
    const same = accounts.some((a) => a.toLowerCase() === owner.toLowerCase());
    if (!same || Number(await provider.request({ method: "eth_chainId" })) !== chain.chainId) {
      throw new Problem("Your other wallet changed its account or network. Go back and check again.");
    }
  }

  async function move(p) {
    const send = (to, data) => p.provider.request({ method: "eth_sendTransaction", params: [{ from: p.owner, to, data, value: "0x0" }] });

    await stillTheSame(p);
    if ((await read(p.provider, p.chain.usdc, Cctp.allowanceData(p.owner, messenger))) < p.amount) {
      progress("Step 1 of 2", "Say yes in your other wallet. This only lets Circle's contract take exactly this amount.");
      if (!(await landed(p.provider, await send(p.chain.usdc, Cctp.approveData(messenger, p.amount))))) {
        throw new Problem("The first step failed on the network. Your money hasn't moved.");
      }
    }
    // The fee may have grown while the person was deciding. Never more than the summary said.
    if ((await circleFee(p.chain)).least > p.fee) throw new Problem("Circle's fee went up. Go back and check again.");
    await stillTheSame(p);
    const data = Cctp.burnData(p.chain, p.to, p.amount, p.fee);
    // A dry run first: a move that would fail is never offered for signing. Public nodes can lag behind the approval.
    for (let attempt = 0; ; attempt++) {
      try {
        await p.provider.request({ method: "eth_call", params: [{ from: p.owner, to: messenger, data }, "latest"] });
        break;
      } catch {
        if (attempt === 4) throw new Problem("Circle's contract refuses this move right now. Your money hasn't moved.");
        await pause(2000);
      }
    }
    progress("Step 2 of 2", "Say yes in your other wallet once more. This moves the money.");
    let hash;
    try {
      hash = await send(messenger, data);
    } catch (error) {
      if (error && (error.code === 4001 || error.code === -32002)) throw error;
      // No clear "no": the wallet may have sent it and lost the connection. Trying again could move the money twice.
      progress("Check your other wallet", "It didn't say whether the money was moved. Look at its history before you try again.");
      return;
    }
    // From here on the money may be on its way: this page never offers to send it again.
    await watch(p, hash);
  }

  async function watch(p, hash) {
    $("p-hash").textContent = `Transaction on ${p.chain.name}: ${hash}`;
    progress("On its way", `Waiting for ${p.chain.name}. Don't send it again.`);
    if (!(await landed(p.provider, hash))) {
      progress("It didn't go through", `${p.chain.name} refused the transaction. Your USDC is still in your other wallet.`);
      return;
    }
    progress("On its way", "Circle is moving your money to Arc. It usually takes about 20 minutes. You can close this page: the money arrives without it.");
    for (;;) {
      await pause(10000);
      const message = await fetch(`${Cctp.IRIS[net]}/v2/messages/${p.chain.domain}?transactionHash=${hash}`, { cache: "no-store" })
        .then((r) => (r.ok ? r.json() : null)).then((j) => j && j.messages && j.messages[0]).catch(() => null);
      if (message && /^0x[0-9a-fA-F]{64}$/.test(message.forwardTxHash || "")) {
        progress("Done", "Circle delivered your money to Arc. Open Gallium to see it.");
        return;
      }
    }
  }

  $("go").addEventListener("click", async () => {
    if (!plan || !$("checked").checked || $("go").disabled) return;
    $("go").disabled = true;
    say("s-error", "");
    try {
      await move(plan);
    } catch (error) {
      say("s-error", explain(error));
      $("go").disabled = !$("checked").checked;
      show("summary");
    }
  });

  // --- Start ---

  chains.forEach((chain, i) => $("from").append(new Option(chain.name, String(i))));
  $("testnet").hidden = net !== "testnet";
  if (Cctp.checkAddress(opened.get("to") || "") === "ok") $("to").value = opened.get("to");
})();
