# allahordan-shop-app

Android WebView app for the Allahordan wholesale store, with Firebase push messages
and a full-screen urgent-order alert.

## Before building
1. **Store address:** set `store_url` in `app/src/main/res/values/strings.xml`.
2. **Firebase:** replace `app/google-services.json` (inside `app/`, not the repository root)
   with your real file. Register the Android app in Firebase with package `com.allahordan.shop`.
   The bundled file is a placeholder: the APK builds with it, but push does not work.
   Alternative: keep the placeholder and save the real file's full text as a repository
   secret named `GOOGLE_SERVICES_JSON`.

## Build
Push the files to `main` (or `master`). Open **Actions**, then **Build debug APK**, and
download the `allahordan-shop-debug-apk` artifact.

Upload the extracted files, not the ZIP. Include the hidden `.github` folder.

Each CI run signs with a new debug key, so uninstall the old APK before installing a new one.

## Sending an urgent alert (FCM HTTP v1)
Send a **data-only** message with no `notification` block. With one, Android shows an
ordinary notification when the app is in the background and the alert screen does not ring.
The Firebase console's notification composer always adds that block, so send from your server.

    POST https://fcm.googleapis.com/v1/projects/YOUR_PROJECT_ID/messages:send

    {
      "message": {
        "token": "DEVICE_TOKEN",
        "android": { "priority": "HIGH", "ttl": "60s" },
        "data": {
          "type": "urgent_order",
          "order_id": "1042",
          "title": "Urgent order",
          "body": "Order 1042 is waiting",
          "url": "https://your-store.example/orders/1042"
        }
      }
    }

- `type`: `urgent_order` or `call` rings. `cancel_call` (with `order_id`) stops it.
  Anything else shows a normal notification.
- `url` opens only if it is https on the same host as `store_url`.
- Get `DEVICE_TOKEN` from the app menu: **Copy device token**.
- Never put a Firebase service-account key in this app or repository.

## Phone behaviour
- Unlocked and in use in another app, Android shows a heads-up banner with a looping alarm
  instead of the full screen. Tap it to open the alert.
- Text-to-speech speaks when the alert screen is open.
- Allow notifications and full-screen notifications. Some phones (Xiaomi, Oppo, Vivo and
  others) also need lock-screen, autostart or battery permissions in Settings.
- A force-stopped app receives no pushes until opened again.
- Debug builds have a **Test urgent alert** menu item.
