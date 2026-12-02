# Demo — Gemini Live Voice Assistant (Android)

Kotlin + Jetpack Compose, minSdk 26, targetSdk/compileSdk 36.

## Setup
1. GitHub repo-তে push করুন।
2. Settings → Secrets and variables → Actions → `GEMINI_API_KEY` নামে আপনার Gemini API key যোগ করুন।
3. Actions ট্যাব থেকে "Android Build" চালান; তৈরি APK পাবেন `demo-debug-apk` artifact হিসেবে।

Local build (ঐচ্ছিক): `gradle wrapper --gradle-version 8.11.1` চালিয়ে wrapper তৈরি করুন, তারপর `GEMINI_API_KEY` কে gradle.properties-এ বা env variable হিসেবে সেট করে `./gradlew assembleDebug` চালান।

## Notes
- মাইক্রোফোন অনুমতি প্রথমবার চাওয়া হবে।
- অন বাটন চাপলে Gemini Live সেশন শুরু হয় এবং AI নিজে থেকে কথা বলা শুরু করে; অফ বাটনে সেশন বন্ধ হয়।
- API key APK-তে থাকে, তাই এটি পাবলিক রিলিজে দেওয়ার আগে একটি backend proxy ব্যবহার করুন।
- প্রিভিউ মডেলের নাম বদলাতে পারে; `GeminiLiveClient.kt`-এর `MODEL` আপডেট করুন।

## Titan Forge (Termux) দিয়ে বিল্ড ও আপডেট
1. এই zip ফোনে রাখুন (Download ফোল্ডার)।
2. Termux-এ `tforge` চালান → "BUILD APK FROM .ZIP" (প্রথমবার) বা "UPDATE PROJECT" (আপডেট)।
3. প্রথমবার Gemini API key জিজ্ঞেস করা হবে; এটি লোকালি সেভ হয় এবং GitHub Secret `GEMINI_API_KEY` হিসেবে সিঙ্ক হয়।
4. বর্তমান সংস্করণ: v1.2 (versionCode 3)। নতুন আপডেটে Titan Forge-এর "Bump version" প্রম্পটে y দিন।

## Version history
- v1.2 (code 3): gradlew (Gradle wrapper) যোগ করা হয়েছে; Titan Forge "No gradlew" সমস্যা ঠিক।
- v1.1 (code 2): Titan Forge-এর জন্য প্রস্তুত; GEMINI_API_KEY environment থেকে নেওয়া হয়।
- v1.0 (code 1): প্রথম সংস্করণ, Gemini Live ভয়েস সেশন ও অন/অফ বাটন।
