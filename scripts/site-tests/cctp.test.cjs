// node --test scripts/site-tests/cctp.test.cjs
const test = require("node:test");
const assert = require("node:assert/strict");
const C = require("../../site/cctp.js");

const TO = "0x862655293f07C9C4cf3B7eCbd33D4553D1E733C9";

test("burn call matches ethers byte for byte", () => {
  const expected = "0x779b432d00000000000000000000000000000000000000000000000000000000017d7840000000000000000000000000000000000000000000000000000000000000001a000000000000000000000000862655293f07c9c4cf3b7ecbd33d4553d1e733c9000000000000000000000000833589fcd6edb6e08f4c7c32d4f71b54bda029130000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000753000000000000000000000000000000000000000000000000000000000000007d000000000000000000000000000000000000000000000000000000000000001000000000000000000000000000000000000000000000000000000000000000020636374702d666f72776172640000000000000000000000000000000000000000";
  assert.equal(C.burnData(C.CHAINS.mainnet[0], TO, 25000000n, 30000n), expected);
});

test("keccak-256 vectors", () => {
  const of = (text) => C.keccak256(new TextEncoder().encode(text));
  assert.equal(of(""), "c5d2460186f7233c927e7db2dcc703c0e500b653ca82273b7bfad8045d85a470");
  assert.equal(of("abc"), "4e03657aea45a94fc7d47ba826c8d667c0d1e6e33a64a036ec44f58fa12d6c45");
});

test("addresses need a right checksum", () => {
  for (const good of [TO, "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", "0xfB6916095ca1df60bB79Ce92cE3Ea74c37c5d359"]) {
    assert.equal(C.checkAddress(good), "ok");
  }
  assert.equal(C.checkAddress(TO.replace("C9C4", "C9c4")), "typo");
  assert.equal(C.checkAddress(TO.toLowerCase()), "typo");
  assert.equal(C.checkAddress("0x" + "0".repeat(40)), "zero");
  for (const bad of ["", "0x12", TO + "0", " " + TO, "anna.eth"]) assert.equal(C.checkAddress(bad), "bad");
});

test("every USDC and messenger address has a right checksum", () => {
  for (const net of ["mainnet", "testnet"]) {
    assert.equal(C.checkAddress(C.MESSENGER[net]), "ok");
    for (const chain of C.CHAINS[net]) assert.equal(C.checkAddress(chain.usdc), "ok", chain.name);
  }
});

test("amounts are exact and never rounded", () => {
  assert.equal(C.parseAmount("25"), 25000000n);
  assert.equal(C.parseAmount("0,000001"), 1n);
  assert.equal(C.parseAmount("25.50"), 25500000n);
  for (const bad of ["", "0", "0.0", "1.0000001", "-1", "1e3", "1 000", "1,000.00", "."]) assert.equal(C.parseAmount(bad), null, bad);
  assert.equal(C.formatAmount(25000000n), "25.00");
  assert.equal(C.formatAmount(1n), "0.000001");
});

test("the fee has no hidden margin and odd answers are refused", () => {
  const list = (fee, med, high) => [
    { finalityThreshold: 1000, minimumFee: 1, forwardFee: { med: 9, high: 9 } },
    { finalityThreshold: 2000, minimumFee: fee, forwardFee: { med, high } },
  ];
  assert.deepEqual(C.forwardFee(list(0, 15638, 15763)), { pay: 15763n, least: 15638n });
  const odd = [
    null, {}, [], list(1, 15638, 15763), list(0, 0, 0), list(0, 15638, "15763"), list(0, 1.5, 2), list(0, 1, 5000001),
    list(0, undefined, 15763), list(0, 15638, undefined), list(0, 20000, 15763),
  ];
  for (const answer of odd) assert.throws(() => C.forwardFee(answer));
});
