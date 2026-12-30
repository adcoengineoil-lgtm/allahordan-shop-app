# AllahordanShop
1. In Firebase, add an Android app with package `com.allahordan.shop`.
2. Put `google-services.json` in `app/`, or save its contents as the GitHub secret `GOOGLE_SERVICES_JSON`.
3. Push to GitHub. Download the APK from Actions > Build APK > Artifacts.

## Send a call (FCM HTTP v1)
POST https://fcm.googleapis.com/v1/projects/YOUR_PROJECT_ID/messages:send
Authorization: Bearer OAUTH_ACCESS_TOKEN (from a service account; keep it on your server)

    {"message": {"topic": "all",
      "android": {"priority": "HIGH", "ttl": "45s"},
      "data": {"type": "voice_call", "title": "Allahordan Shop",
               "audio_url": "https://example.com/message.mp3"}}}

Send `data` only. A `notification` block stops the call screen from appearing in the background.
