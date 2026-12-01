# 4. Security threat model (local only, no app lock)

Choices from you: local backup and restore only, no cloud, no sync, no app lock. Priority: data integrity and reliable recovery, minimal dependencies.

## 4.1 What Android storage encryption actually does
On Android 10+ the phone's user data is encrypted with file-based encryption, tied to your screen lock. It protects the data when the phone is **off or has not been unlocked since boot**, for example a lost or stolen powered-off phone, or someone reading the flash chip. After you unlock the phone once, the data is available to the system and to any app or person who gets past it. So: strong against theft of a locked phone; no protection from someone you hand the unlocked phone to, since the app has no lock.
Koshari's database lives in the app's private storage. Other apps cannot read it on a normal phone. A rooted phone, a malicious accessibility app, or a person with the unlocked phone can see everything.

## 4.2 What backup encryption does
An unencrypted backup file is a readable copy. Anyone who gets the file reads all your finances. An encrypted backup (passphrase you choose) protects the file when it is stored in Downloads, a USB drive, or sent by you to another place. It protects only as well as the passphrase, and **if you lose the passphrase the backup cannot be recovered by anyone**. Koshari will say this at creation and require a test restore prompt.

## 4.3 Threats and responses

| Threat | Protection | Residual risk |
|---|---|---|
| Phone lost or stolen, locked | Android file encryption | Weak phone screen lock |
| Someone uses your unlocked phone | None (no app lock, by your choice) | Accepted |
| Backup file leaks | Encrypted backup | Weak or lost passphrase |
| Corrupt database or crash | Atomic transactions, integrity check on start, automatic pre-change safety copy | Disk failure |
| Bad restore | Validate then swap, keep previous | None known |
| Silent data loss | Scheduled local backup, "last good backup" age shown, restore test | You must keep copies off the phone |
| Android auto cloud backup | Disabled in the manifest. No cloud copy exists | You lose data on phone loss unless you keep backups elsewhere |
| Malicious dependency | Few dependencies, pinned versions, licence register, no network permission | Supply chain risk in Google/Kotlin tools |
| Screenshots and recents | Optional hide-from-recents switch, off by default | Accepted |
| Update with a different key | Android blocks it | Losing the signing key (section 3.6) |

## 4.4 Statements the app will not make
It will not claim bank-grade security or say data is "safe". It will state the above in plain words on the backup screen.
