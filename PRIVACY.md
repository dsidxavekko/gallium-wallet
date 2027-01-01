# Privacy

Gallium Wallet is a self-custody wallet. This page says plainly what stays on the phone, what leaves it, who can see it
and what is public by nature. It describes the app in this repository.

_Last updated: 2027-01-01. The optional Gallium server described below runs on a rented virtual server (Vultr); the
sections about it apply only to a build that is configured with a server address._

## The short version

- **No account, no email, no phone number, no name.** The app never asks for any of them.
- **No analytics, no crash reports, no ads, no trackers.** A test in the build fails if one is added.
- **Your keys never leave the phone, and your recovery phrase never leaves it readable.** Not to us, not to anyone. The
  one copy that can leave is the encrypted Google Drive backup, and only if you make it (see below).
- **Your wallet address is not secret from the network.** Reading your balance means asking a node about your address,
  and payments are public by design (see [What the blockchain makes public](#what-the-blockchain-makes-public)).
- **No automatic backups.** The app's files are not copied to any cloud. The only thing that can go to your own Google Drive
  is a recovery-phrase copy you choose to make, locked with a password only you know (see below).

## What is stored on your phone

Everything is stored in the app's private storage and is removed when you uninstall the app.

| Data | How it is protected |
|---|---|
| Recovery phrase | Encrypted (AES-256-GCM) under a random wallet key. That key is itself locked by your PIN and, if you turn it on, by your fingerprint or face. |
| PIN and failed-attempt counter | The PIN is never stored. Only a slot that can be opened with it is. |
| Contacts (names and addresses you add) | Encrypted with an Android Keystore key. |
| History cache, scheduled transfers, split bills, payment notes you wrote | Encrypted with Android Keystore keys. |
| Settings (theme, currency, hidden tokens, which tips you have seen) | Plain app preferences. They contain no keys or phrases. |
| Home-screen widget | The balance text it shows, whether it is hidden, when it was updated and the network. No address, no keys. |
| Alert bookkeeping (when alerts are used) | What the last background check saw, per network: balances, the number of transactions and the token permissions. **Not encrypted**; app-private storage only. No keys or phrase. |

The app asks Android for three permissions: **Internet**, **Camera** (only to scan a QR code; no picture is stored or
sent) and **Notifications** (only if you turn the alerts on). It also uses **NFC**, which Android grants without a
question, only while *Receive → Tap phones together* is open: the phone then shows a payment link (your public address
and the amount you asked for, the same as the QR code) to a phone held against it. Nothing is sent over the internet.

## What leaves the phone, and to whom

| Who | When | What they can see |
|---|---|---|
| **Arc RPC node** (Circle: `rpc.testnet.arc.io`, `rpc.mainnet.arc.io`) | Whenever the app reads a balance, prepares a payment or sends one | Your IP address and your wallet address, the payments you send (as signed transactions) and what you ask about. Never your phrase or keys. |
| **Backup Arc RPC nodes** (Blockdaemon: `rpc.blockdaemon.*.arc.io`; QuickNode: `rpc.quicknode.*.arc.io`) | Only while Circle's node can't be reached (no connection, a timeout, a server error); the app goes back to Circle's node on its own after a few minutes | The same as for the Arc RPC node above: your IP address, your wallet address, the payments you send and what you ask about. Never your phrase or keys. These companies are not run by Circle and have their own privacy policies. |
| **Arc block explorer** (testnet: `explorer.testnet.arc.io`) | Only in a build **without** a server, on Testnet: history, permissions, token checks, hidden junk tokens, look-alike address warnings, payment notes. In any build, when you open a transaction on the explorer's website in your browser | Your IP address and your wallet address, or the address of a token or recipient you look up. |
| **Google** (only if you tap "Back up to Google Drive"; `accounts.google.com` / Play services, `www.googleapis.com`) | When you make or restore a backup | That your Google account uses the app, and a small encrypted file in a hidden app folder of your Drive. The file is encrypted on the phone with your backup password (AES-256-GCM, key from PBKDF2 with 600,000 rounds), so Google cannot read the phrase. We never see the file or the password. If you forget the password, the backup cannot be opened by anyone. |
| **Exchange-rate service** (`api.frankfurter.dev`, central bank rates) | At most once a day, only when a total in another currency is needed | A request for the EUR/USD rate, or for the dollar's rate in the currency you chose (for example CZK). Nothing about you or your wallet. |
| **Circle's faucet** (`faucet.circle.com`, testnet only) | When you tap "Open faucet" in the tutorial | The app copies your address to the clipboard and opens the site in your browser. What you do there is between you and the site. |
| **"Add from another network"** (our page on GitHub Pages, and Circle's `iris-api.circle.com`) | When you open that page from Receive | The app contacts nobody itself: it opens or copies a link. Your address is after the `#` in the link, which browsers do not send to the web server, but it stays in your browser's history. GitHub sees your IP address. The page asks Circle for the fee and the status, so Circle sees your IP address, the network you move from and the transaction. Your other wallet and the networks you use there see what they always see; the transfer is public and links that wallet's address to your Gallium address. |
| **Gallium server** (optional, see below) | Only in a build configured with a server address | See the next section. |

The app talks to no other servers. Operators of the services above have their own privacy policies and may log what
they receive; we do not control them. Using a VPN hides your IP address from them.

## The optional Gallium server

A build can be pointed at a server run by the app's publisher (`gallium.server` at build time). Without one, none of
this applies and the features below are simply absent. It does these things:

1. **"Check this address"**: only when you tap the button on the recipient step of Send. The server receives the
   **recipient's address and the chain ID**. It answers with a green, yellow or red advice card. It never receives your
   own address, a phrase or keys, and the advice never blocks or approves a payment.
2. **The explorer window**: in a build with a server (the published releases are such builds), everything the app reads
   from the block explorer goes through the server, **on both Arc Testnet and Arc Mainnet**: history, permissions, token
   checks, hidden junk tokens, look-alike warnings, the background alerts and payment notes. The server therefore sees
   **your own wallet address** whenever those screens or checks refresh, and the address of a token you check, together
   with the connection it arrives on. For a payment note it also sees the recipient's address, but the app looks up
   their note key only after you tap "Add a note". **If you do not want a server to know which address is yours, use a
   build without one** (on Arc Testnet the app then asks the public explorer directly; on Arc Mainnet there is then no
   history or permission list).
3. **"Check this app"** on the App permissions screen: only when you tap it. The server receives the **address of the
   app that holds the permission** (a contract) and the chain ID, and answers with an advice card. These checks are
   not recorded.
4. **"Explain this"** in a transaction's details: only when you tap it. The server receives **that transaction's hash**
   and the chain ID. The hash is public, but it points to your own transaction, so the server can tell it is yours.
   The server reads the transaction from the explorer and a language model writes the explanation from cleaned facts
   (method name, numbers, shortened addresses, token amounts); the explanation is kept in the server's memory by hash,
   without anything about you, until the server restarts.
5. **Version and notices**: when the app opens, it asks the server for the newest version number and any message from
   the publisher (for example "payments are slow right now"), naming only the network the app is on. Nothing about you
   is sent with this request.
6. **"Report this address"** in a transaction's details: only after you pick a reason and confirm. The server receives
   **the reported address, the chain ID and the reason** (one of three fixed words). It keeps the address, the reasons,
   a counter and the days of the first and last report, tells the publisher by Telegram, and changes nothing until the
   publisher has checked it by hand.
7. **"Send feedback"** in Settings: only when you tap Send. The server receives **the text you wrote and the app's
   version**, stores them with the day, and forwards them to the publisher by Telegram (so Telegram carries that text
   too). The app refuses to send text that looks like a recovery phrase or a private key.

What the server does with it:

- **No request logs and no IP logs.** The IP address is used only for rate limiting, in memory, as a salted hash that
  is lost on restart. The reverse proxy in front of it (Caddy) writes no access log. The hosting provider (Vultr) sees
  traffic to the server like any network operator but not its contents, which are encrypted (HTTPS).
- **It keeps a record of checked recipient addresses**: the address, the chain, the colour and reasons of the result,
  the day (not the time) of the first and last check, and a counter. **Not** stored: IP address, any identifier of your
  phone, time of day, the order of requests, or anything from the app. Records for explorer-window requests are not
  kept at all. A record is reused for a few days to answer faster. Because it lists addresses people were about to pay,
  it is treated as sensitive and access is restricted.
- **Other services behind the server.** A block-explorer data provider (Blockscout) receives the queries the server
  makes for you, and GitHub is asked once an hour for the newest release. A language model writes the short advice
  sentence; it is given only the colour and fixed reason codes, never an address. For "Explain this" it is given the
  cleaned facts of that one transaction, never your address in full.
- **Backups of the server's database.** The database (checked addresses, reports and feedback) is backed up regularly.
  The copy is encrypted before it leaves the server and is kept off the server with a third-party service; the key that
  opens it is not stored on the server.
- The server is outside this repository. Its own notes are in its project documentation.

## What the blockchain makes public

Payments on Arc are recorded on a public blockchain. Anyone can see the sender, the recipient, the token, the amount and
the time of every payment, and this can never be erased. Payment notes are encrypted so that only the recipient can read
them, but the encrypted bytes are public. "Receive notes" in Settings sends one empty payment from your wallet to itself:
it is public like any payment, and from then on your wallet's public key can be worked out from it (this is true of every
signed transaction, and is exactly what lets people write you a note). To write a note to someone, the app asks the
explorer for that person's recent transactions and the node for one or more of them, only after you tap "Add a note", so the
explorer (or the server in front of it) and the node then see the recipient's address, as in any look-up. An address is not a name, yet if someone learns which address is yours, they
can see everything it ever did. Do not post your address publicly if you want your payments to stay unlinked from you.

## Notifications and background checks

Incoming-money and suspicious-activity alerts are **off** until you turn them on in Settings. When on, the app checks
the chain about every 15 minutes in the background (asking the node and, where needed, the explorer or server as
described above). The result is compared and shown on the phone only. Notifications never contain amounts, contact names or
addresses, not even when the phone shows full notification content on the lock screen: they only say what kind of thing
happened, and the app shows the details once opened. Scheduled transfers are only reminders on your phone: nothing is signed ahead of time.

## Files and pictures you share

- **Receipt**: "Share receipt" makes a picture of one payment and hands it to the app you pick, with a link to the payment on
  the explorer. The picture is kept in memory, not in a file. It holds the amount, the date, the network and the other
  side's address; the contact's name only if you switch it on; never your own address or a note. The link, though, leads to
  the public record of the payment, which shows both addresses.
- **History as a file**: "Save as a file" writes a table of your payments, with names, addresses and amounts, where you
  choose. It is **not encrypted**, and Gallium has no control over it afterwards. To make it, the app reads your history from
  the explorer (or the server in front of it) back to the first payment.

## Clipboard

"Copy address" and "Copy link" put what you asked for on the clipboard. When you paste a recovery phrase to import a
wallet, the app clears the clipboard right after reading it. Screens that show the phrase or ask for the PIN block
screenshots and screen recording.

## Your choices

- Do not use the optional check, or use a build without a server.
- Keep alerts off.
- Delete everything on the phone by uninstalling the app or clearing its storage. Your recovery phrase then remains the
  only way back into the wallet, so keep it somewhere safe first.
- Data already on the blockchain, or in third-party services above, cannot be deleted by us.

## Children

The app is not meant for children and does not knowingly collect anything from anyone.

## Changes

If this page changes, the date at the top changes, and the change is visible in this repository's history.

## Contact

For privacy questions or to report a problem, open an issue in this repository. For a security problem, use GitHub's
private reporting as described in [SECURITY.md](SECURITY.md).
