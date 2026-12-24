# Ego Wallet for Android

Native Android wallet for the Ego blockchain, built with Kotlin and Jetpack Compose. It is the Android version of the Ego Wallet iPhone app and talks to the network the same way: through Ego Desktop computers that act as gateways. Keys and signatures never leave the phone.

## What is in this repository

| Folder | What it is |
| --- | --- |
| `egokit/` | Kotlin library: keys, addresses, 24-word phrases, transaction signing, gateway client and gateway directory. Plain JVM, tested on CI. |
| `app/` | The Android app (Compose UI). |

The quantum-safe parts (Dilithium signatures, mainnet hybrid addresses and more) come from `ego-wallet-core`, the same Rust library Ego Desktop and the iPhone app use, so every phone derives byte-identical keys and addresses. CI builds it for Android from the `ego-blockchain-` repository at the tag in `CORE_REF`.

## Status

Done:

- Create a wallet (24 words, check 3 of them) or restore from 24 words or the raw seed
- Seed kept encrypted with an Android Keystore key that only opens after fingerprint, face or the phone's PIN; never backed up
- App lock: locks when you leave the app, unlock with fingerprint or PIN
- Authenticator app (6-digit codes) for payments and for showing the 24 words
- Balance, activity, send (with QR scan) and receive (QR)
- Testnet and mainnet, gateway discovery with signed announcements and pinned certificates
- Settings: address, recovery phrase, network, log out
- Games: Node Link (daily boards, stars, top list, pot) and Block Hop (climb, top lists); wins pay EGOC through the game server or, once the chain runs the game, through on-chain game claims checked by the block makers
- Chat: sealed messages through the gateways (v1 and post-quantum v2 envelopes), contact cards and signed requests, replies, reactions, edits, delete for everyone, blocking, names and pictures, the account record shared with Ego Desktop, the post-quantum key switch when there is no Ego Desktop, and Ego AI
- Storage: plans paid in EGUSD with auto-renew, files encrypted on the phone in 256 KB AES-GCM blocks, upload and download through the gateways, optimize phone storage, Ego links, on-chain storage records, files on your Ego Desktop, convert EGOC to EGUSD, and photos and videos in chat
- Explorer: .eo sites checked on the phone (owner signature and every file fingerprint), the web over HTTPS, tabs, downloads, and window.ego for .eo apps (address sharing and contract calls, each approved on the phone)
- P2P Trade (in Settings): the offer book for every coin with prices, limits and trader records, posting and closing EGOC offers
- Staking, Governance and theft holds (in Settings): stake and unstake, stake and knowledge votes with hidden answers revealed by the phone, new proposals with knowledge tests, spam reports, hold votes, appeals and return votes
- Buy (mainnet, from January 1, 2027): card or crypto through the payment server, receipts checked against the sale wallet's signature, coins claimed to the wallet
- Pre-sale (testnet, until mainnet): price rounds, card checkout or crypto to the treasury, password-sealed IOU files made by the Rust core, opened and shared from the phone
- Earnings: live rate, session counter, reward breakdown and node status from your own Ego Desktop (direct or forwarded by other gateways), and rewards paid on chain
- EGUSD: balance, convert EGOC and pay EGUSD; payments made with no node in reach wait on the phone and go out in order once one answers, with retry and cancel
- Shielded EGOC: notes found in the pool from every device (Ego Desktop, extension, phones), shield in fixed-size notes, unshield with zero-knowledge proofs made on the phone
- Other coins: BTC, ETH, BNB, SOL, ADA, XRP, TRX, LTC, DOGE, USDT and USDC at the addresses Ego Desktop derives from the same phrase, balances from public services, receive with QR, send signed on the phone by the Rust core (pre-sale IOUs can pay the treasury from here)
- Local gateways: Ego Desktop computers on the same Wi-Fi found over DNS-SD (Android NSD) with their pinned certificates, tried first
- Activity: All, Sent, Received and Rewards (each asked of up to 3 gateways and every local one, kept on the phone), 5, 10 or 50 to a page with older pages loaded on demand, and a detail view that checks the block with a second Ego Desktop
- Alerts: payments sent and received, new messages and contact requests (read in the background with a separate reader key the wallet signs for, which can only see that mail is waiting), Governance reveals that are due and Storage renewals that need EGUSD, checked every 15 minutes by WorkManager; tapping one opens the right page. Messages you send also ask the push server to alert the other person's iPhone, with a preview only the two of you can open. Push to Android phones needs Firebase Cloud Messaging, which the push server doesn't speak yet

## Build

CI (`.github/workflows/android.yml`) builds the native library, runs the EgoKit tests against it and uploads a debug APK as an artifact.

Local build needs JDK 17, the Android SDK and NDK, Rust with the Android targets and `cargo-ndk`:

```sh
git clone https://github.com/ego-blockchain/ego-blockchain-.git core-src
cd core-src && git checkout wallet-core-0.7.0
sed -i 's/^crate-type = .*/crate-type = ["rlib", "staticlib", "cdylib"]/' crates/ego-wallet-core/Cargo.toml
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 --platform 26 -o ../ego-android/app/src/main/jniLibs build --release -p ego-wallet-core
cd ../ego-android && gradle :app:assembleDebug
```
