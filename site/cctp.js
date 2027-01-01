// Circle CCTP v2, source side only: move USDC from another network to Arc. Pure functions, no network, no page.
// Tested with vectors from ethers in scripts/site-tests/cctp.test.cjs.
"use strict";
(function (root) {
  const ARC_DOMAIN = 26;
  // "cctp-forward" in 24 bytes, hook version 0, no extra data: asks Circle to do the last step on Arc and pay its fee
  // there, out of the amount. Without it the money would wait for a transaction on Arc that nobody sends.
  const FORWARD_HOOK = "636374702d666f72776172640000000000000000000000000000000000000000";
  // Any caller may finish the transfer on Arc; the money can only go to the recipient either way.
  const ANY_CALLER = "0".repeat(64);
  const STANDARD = 2000;
  const USDC_DECIMALS = 6;

  const MESSENGER = { mainnet: "0x28b5a0e9C621a5BadaA536219b3a228C8168cf5d", testnet: "0x8FE6B999Dc680CcFDD5Bf7EB0974218be2542DAA" };
  const IRIS = { mainnet: "https://iris-api.circle.com", testnet: "https://iris-api-sandbox.circle.com" };

  // Domains, messengers and USDC addresses were read back from each chain: localDomain(), remoteTokenMessengers(26).
  const CHAINS = {
    mainnet: [
      { name: "Base", chainId: 8453, domain: 6, usdc: "0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913" },
      { name: "Arbitrum", chainId: 42161, domain: 3, usdc: "0xaf88d065e77c8cC2239327C5EDb3A432268e5831" },
      { name: "OP Mainnet", chainId: 10, domain: 2, usdc: "0x0b2C639c533813f4Aa9D7837CAf62653d097Ff85" },
      { name: "Polygon", chainId: 137, domain: 7, usdc: "0x3c499c542cEF5E3811e1192ce70d8cC03d5c3359" },
      { name: "Ethereum", chainId: 1, domain: 0, usdc: "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48" },
    ],
    testnet: [
      { name: "Base Sepolia", chainId: 84532, domain: 6, usdc: "0x036CbD53842c5426634e7929541eC2318f3dCF7e" },
      { name: "Arbitrum Sepolia", chainId: 421614, domain: 3, usdc: "0x75faf114eafb1BDbe2F0316DF893fd58CE46AA4d" },
      { name: "Ethereum Sepolia", chainId: 11155111, domain: 0, usdc: "0x1c7D4B196Cb0C7B01d743Fbc6116a902379C7238" },
    ],
  };

  // --- Keccak-256, only for the checksum in addresses ---

  const MASK = (1n << 64n) - 1n;
  const rotl = (x, n) => (n === 0n ? x : ((x << n) | (x >> (64n - n))) & MASK);

  function keccak256(bytes) {
    const s = new Array(25).fill(0n);
    const rate = 136;
    const padded = new Uint8Array(Math.ceil((bytes.length + 1) / rate) * rate);
    padded.set(bytes);
    padded[bytes.length] ^= 0x01;
    padded[padded.length - 1] ^= 0x80;
    for (let at = 0; at < padded.length; at += rate) {
      for (let i = 0; i < rate; i++) s[i >> 3] ^= BigInt(padded[at + i]) << BigInt(8 * (i % 8));
      permute(s);
    }
    let hex = "";
    for (let i = 0; i < 32; i++) hex += Number((s[i >> 3] >> BigInt(8 * (i % 8))) & 255n).toString(16).padStart(2, "0");
    return hex;
  }

  function permute(s) {
    let lfsr = 1;
    for (let round = 0; round < 24; round++) {
      const c = [0, 1, 2, 3, 4].map((x) => s[x] ^ s[x + 5] ^ s[x + 10] ^ s[x + 15] ^ s[x + 20]);
      for (let x = 0; x < 5; x++) {
        const d = c[(x + 4) % 5] ^ rotl(c[(x + 1) % 5], 1n);
        for (let y = 0; y < 25; y += 5) s[x + y] ^= d;
      }
      let x = 1, y = 0, current = s[1];
      for (let t = 0; t < 24; t++) {
        [x, y] = [y, (2 * x + 3 * y) % 5];
        const next = s[x + 5 * y];
        s[x + 5 * y] = rotl(current, BigInt((((t + 1) * (t + 2)) / 2) % 64));
        current = next;
      }
      for (let row = 0; row < 25; row += 5) {
        const r = s.slice(row, row + 5);
        for (let i = 0; i < 5; i++) s[row + i] = r[i] ^ (~r[(i + 1) % 5] & MASK & r[(i + 2) % 5]);
      }
      for (let j = 0; j < 7; j++) {
        if (lfsr & 1) s[0] ^= 1n << BigInt((1 << j) - 1);
        lfsr = lfsr & 0x80 ? (lfsr << 1) ^ 0x171 : lfsr << 1;
      }
    }
  }

  /** The address with its EIP-55 checksum. [address] must be 0x and 40 hex characters. */
  function checksum(address) {
    const lower = address.slice(2).toLowerCase();
    const hash = keccak256(new TextEncoder().encode(lower));
    return "0x" + [...lower].map((ch, i) => (parseInt(hash[i], 16) >= 8 ? ch.toUpperCase() : ch)).join("");
  }

  /** "ok", "bad" (not an address), "typo" (wrong checksum, or none to check) or "zero". Gallium always shows the checksum. */
  function checkAddress(text) {
    if (!/^0x[0-9a-fA-F]{40}$/.test(text)) return "bad";
    if (/^0x0{40}$/.test(text)) return "zero";
    return checksum(text) === text ? "ok" : "typo";
  }

  /** USDC units (6 digits) from what a person typed, or null. Never rounds. */
  function parseAmount(text) {
    const match = /^(\d{1,12})(?:[.,](\d{1,6}))?$/.exec(text.trim());
    if (!match) return null;
    const units = BigInt(match[1]) * 1000000n + BigInt((match[2] || "").padEnd(USDC_DECIMALS, "0"));
    return units > 0n ? units : null;
  }

  function formatAmount(units) {
    const fraction = (units % 1000000n).toString().padStart(6, "0").replace(/0+$/, "");
    return (units / 1000000n).toString() + "." + fraction.padEnd(2, "0");
  }

  /**
   * Circle's fee for delivery on Arc, from its fee list: `pay` is its "high" price, `least` the "med" one it recommends
   * not to go below. Circle takes all of what is allowed, not just what the gas cost, so there is no extra margin here.
   * The slow, standard move has no fee of its own; if Circle adds one, this page stops.
   */
  function forwardFee(fees) {
    const entry = Array.isArray(fees) ? fees.find((f) => f && f.finalityThreshold === STANDARD) : null;
    const { med, high } = (entry && entry.forwardFee) || {};
    if (!entry || entry.minimumFee !== 0 || !Number.isSafeInteger(high) || !Number.isSafeInteger(med)) throw new Error("fee");
    if (med <= 0 || high < med) throw new Error("fee");
    // $5: far above anything seen (about $0.02). A wrong answer must not take the money.
    if (high > 5000000) throw new Error("fee");
    return { pay: BigInt(high), least: BigInt(med) };
  }

  const word = (value) => BigInt(value).toString(16).padStart(64, "0");

  const approveData = (spender, amount) => "0x095ea7b3" + word(spender) + word(amount);
  const allowanceData = (owner, spender) => "0xdd62ed3e" + word(owner) + word(spender);
  const balanceData = (owner) => "0x70a08231" + word(owner);

  /** depositForBurnWithHook(amount, Arc, recipient, usdc, any caller, maxFee, standard, forward hook). */
  function burnData(chain, to, amount, fee) {
    return "0x779b432d" + word(amount) + word(ARC_DOMAIN) + word(to) + word(chain.usdc) + ANY_CALLER + word(fee) +
      word(STANDARD) + word(256) + word(32) + FORWARD_HOOK;
  }

  const api = {
    ARC_DOMAIN, MESSENGER, IRIS, CHAINS, keccak256, checksum, checkAddress, parseAmount, formatAmount, forwardFee,
    approveData, allowanceData, balanceData, burnData,
  };
  if (typeof module !== "undefined") module.exports = api;
  else root.Cctp = api;
})(globalThis);
