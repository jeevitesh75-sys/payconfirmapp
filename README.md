# PayConfirm app (Android)

One APK that runs your PayConfirm server on the phone. No Termux, no commands.

1. Install the APK.
2. Tap **Upload my QR image** and choose your UPI QR (the app reads your UPI ID from it), or type your UPI ID. Tap **RUN**.
   The pay page then shows your QR, and its **Pay now** button opens your payee in the customer's UPI app with the amount empty. The customer types the exact amount shown.
3. Turn on the three items under **Setup** (notification access, battery Unrestricted, notifications).
4. Copy the link and the API key from **Connect your website** into your site's env:
   ```
   PAYCONFIRM_URL=https://something.trycloudflare.com
   PAYCONFIRM_API_KEY=pc_...
   PAYCONFIRM_WEBHOOK_SECRET=...   (only if you set a Webhook URL)
   ```
   Do not want to edit the env after every restart? See **Auto-update link** below.
The website API is the same as before: `POST {URL}/api/payments` with `Authorization: Bearer {API_KEY}`,
customer opens `payUrl`, webhook `payment.paid` signed with HMAC-SHA256 (`X-PayConfirm-Signature`, `X-PayConfirm-Timestamp`).

## Good to know
- The free link changes every time the app restarts. Use **Advanced** to put a Cloudflare tunnel token and your own address, and the link never changes. Or use **Auto-update link** (next point).
- **Auto-update link (no env changes):** the app writes each new link into `payconfirm-link.json` in a PUBLIC GitHub repo, and your website reads the current link from there.
  1. Make a new public GitHub repo (tick "Add a README"). Use a separate repo, not the one that holds this app.
  2. Make a fine-grained token: Only select repositories > that repo, Repository permissions > **Contents: Read and write**.
  3. In the app, fill **GitHub repo (owner/repo)** and **GitHub token**, tap **Save and test**. It toasts success or the error. The app log shows every result (the token is never logged).
  4. Tap **Copy relay link** and put it in your website as `PAYCONFIRM_LINK_URL` (it is also in **Copy all**). Websites then need no env change on restart.
  The app publishes when the tunnel link appears, again when the app starts with a known link, and when you tap Save. It does nothing if you use a stable Cloudflare tunnel.
  Limits: `raw.githubusercontent.com` can cache for up to about 5 minutes (the website's `?t=` parameter usually bypasses it). A customer already on an old pay page when the app restarts has to reload it.
- Only notifications from apps listed under "Apps to read" are trusted (default PhonePe, Google Pay, Paytm, BHIM, SBI).
- Bank SMS reading is not in this version. Payments with no notification on the phone need **Open admin > Mark as paid**.
- Keep the phone online and charged. On Samsung set the app battery to **Unrestricted**.

## Build
Push to GitHub. The workflow builds cloudflared for Android, builds the APK, and publishes it under **Releases > latest**.
The core server logic is plain Java in `app/src/main/java/shop/payconfirm/core`. Test it on a PC: `javac -d out app/src/main/java/shop/payconfirm/core/*.java test/CoreTest.java && java -cp out CoreTest` (run from this folder).
The release keystore `app/payconfirm.jks` is in the repo so every build is signed the same. Keep the repo **private**.
