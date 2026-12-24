# Push test

A throwaway app that checks whether notifications can reach a closed Android app without a Firebase
project. It is separate from the real app in [`android/`](../android).

The app uses [UnifiedPush](https://unifiedpush.org/kdoc/embedded_fcm_distributor/) to get an address
from Google Play services with only a VAPID public key. `sender/send.js` signs a web push message
with the private key and posts it to that address. The app records how long each message took and
whether the phone was asleep.

```sh
./gradlew assembleRelease testDebugUnitTest
cd sender && npm install && node send.js <keys.json> <address.json> "Test 1"
```

The private key and the phone's address are never committed. The app holds only the public key.
