# Allahordan Shop
ফ্রি ও অ্যাড-মুক্ত WebView অ্যাপ, FCM ভয়েস কল অ্যালার্টসহ।

## বিল্ড
1. Firebase-এ `com.allahordan.shop` অ্যাপ যোগ করুন।
2. `google-services.json` রাখুন `app/` ফোল্ডারে।
3. GitHub-এ push করুন, অথবা Actions > Build APK > Run workflow চাপুন।

## টেস্ট মেসেজ (FCM HTTP v1)
ঠিকানা: `https://fcm.googleapis.com/v1/projects/` + আপনার project_id + `/messages:send`
সার্ভিস অ্যাকাউন্টের OAuth টোকেন লাগবে; সেটি অ্যাপে বা রিপোতে রাখবেন না।

```json
{"message": {"topic": "all",
  "android": {"priority": "HIGH", "ttl": "45s"},
  "data": {"type": "voice_call", "title": "Allahordan Shop",
           "message": "আপনার অর্ডারটি প্রস্তুত"}}}
```
রেকর্ড করা অডিও বাজাতে `data`-তে `audio_url` (HTTPS লিংক) যোগ করুন। না দিলে `message` পড়ে শোনানো হবে।
