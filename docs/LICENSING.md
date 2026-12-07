# libsignal licensing — what it means for LockChat

*Not legal advice. Have a lawyer confirm before you distribute.*

## Facts found
* libsignal (the Signal Protocol library behind `org.signal:libsignal-android`) is licensed **AGPL-3.0**. Signal's repository also states that **use outside of Signal is unsupported** and that APIs change without notice. In 2016 Signal explained it prefers copyleft so it can see how its protocol is used and modified.
* I found **no public commercial / non-AGPL license offering** from Signal. Whether one can be negotiated is unknown; you would have to ask them.

## If you distribute LockChat as a closed-source Android app
That is **not compliant** with AGPL-3.0. In practice:
1. Giving users the APK is "conveying". The app links libsignal, so the app as a whole must be offered under AGPL-3.0.
2. You must give every recipient the **complete corresponding source** (your Kotlin code, build scripts, resources), and they may copy, modify and redistribute it. You may not add terms that forbid that.
3. Obfuscation, a "private beta", or a click-through that forbids redistribution does not change this. Violating it can terminate your license and exposes you to copyright claims.
4. Things you **can** still keep private: your Supabase backend (database, edge functions, secrets, server config) because it does not contain libsignal and talks to the app over the network; your keys/credentials; your brand and trademarks. You can still charge for the app and run an invite-only service.
5. Assets with their own licenses (the Apple emoji files you supplied) cannot simply be placed in a public AGPL source repository unless that license allows redistribution. Resolve this separately.

Publishing the client source does **not** weaken end-to-end encryption: Signal itself is open source, and security rests on keys, not on secret code.

## Options (nothing has been changed in the code)
| Option | License | Notes |
|---|---|---|
| **A. Keep libsignal, publish LockChat's client source under AGPL-3.0** | AGPL-3.0 | Least work, strongest and most reviewed protocol (PQXDH + Double Ratchet). Matches your "transparent security" story. |
| **B. Ask Signal for a commercial license** | unknown | Possible but unconfirmed; do not plan on it. |
| **C. vodozemac** (Matrix Olm/Megolm in Rust) | Apache-2.0 (I did not see the license file in my search; verify) | Permissive, so closed source is fine. Audited by Least Authority in 2022 and used by Element. Not the Signal Protocol (no Kyber/PQ, different key model). A third-party write-up reports a non-contributory Diffie-Hellman issue disclosed in Feb 2026 and fixed in 0.10.0: pin a current version. Android access is via Matrix's Rust SDK bindings, which are less turnkey than libsignal. |
| **D. MLS (RFC 9420): mls-rs or OpenMLS** | mls-rs: Apache-2.0 OR MIT (confirmed). OpenMLS: believed MIT, verify | IETF standard, group-first. mls-rs states it has **not yet had a full third-party audit**; Android bindings need work (UniFFI). |
| Tink / libsodium / raw primitives | Apache-2.0 / ISC | Primitives only; assembling a messaging protocol from them is homemade cryptography, so **rejected**. |

**Recommendation:** if closed source is not a hard requirement, choose **A**. If it is, choose **C** only after a fresh look at its current audit status. Switching affects only `:core:crypto` (behind the `CryptoEngine` interface), the key-bundle tables/RPCs, and the crypto tests; delivery, UI and RLS stay.
