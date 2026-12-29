# Optional download checksum

In the download confirmation, choose **SHA-256**, enter 64 ASCII hexadecimal characters from an independently trusted source, then choose **Review**. Compare the complete destination and normalized checksum before selecting **Download**. Editing the hash clears it and requires a new review. The original Download action remains available when no expected checksum was requested. A matching checksum verifies byte identity only. It cannot establish authorship or safety.

The protected editor rejects spaces, prefixes, non-ASCII digits and extra characters. Long pastes leave an invalid extra character to avoid accepting a valid prefix. There is no automatic clipboard access, logging, persistence or transmission of the expected digest. The editor requests no autofill, content capture or personalized IME learning. The device keyboard can still see typed input. The UI rechecks page and site policy on confirmation. Stale dialogs cannot approve a transfer.

The worker clones the expected bytes before the UI clears its buffer. DownloadTransfer compares the whole body, including any resumed prefix, using JCA SHA-256. A mismatch truncates and closes the anonymous staging file, prevents a receipt and prevents opening the system picker. **Try again** opens an empty checksum editor. It makes no request until the user reviews and approves again. No new permission, redirect, credential, file-launch or background behavior is introduced.

The existing independent staging and output checks still apply. Without a read grant, the saved copy remains explicitly unverified. Provider readback corruption reports an incomplete or incorrect output. Users may need to remove that file themselves.

Use a synthetic download with a known digest. Test correct, malformed, missing and incorrect values. Interrupt a download with a strong ETag and resume it with a valid range response. A digest mismatch must leave no receipt, provider picker or saved output. Require explicit review before trying again. Test access revocation, private mode, large text, screen readers, untrusted input methods and corrupt provider readback. Device and provider behavior remain unverified.
