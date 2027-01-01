# NELVIS SMS

Send SMS from your programs, through the SIM card of an Android phone you own. No SMS provider: you pay your usual phone plan.

[Version française](README.fr.md)

- **Server**: one Python file, no dependency, SQLite. A web page to approve phones, send a test and read the history.
- **Phone**: a small Android app, 500 lines of Java without any library, built without Gradle. It only asks for the right to send SMS, never to read them.
- **Safe to repeat**: each SMS has your own `key`. Sending the same key twice sends one SMS.

Made for small volumes: "your parcel has arrived", "your dress is ready".

## Is it for you?

It sends, and that is all. SMS Gateway for Android (capcom6), textbee and httpSMS do more: receiving, end-to-end encryption, multimedia. Choose this one if you want something small enough to read entirely.

## Install

1. On a server with Docker:

   ```sh
   git clone https://github.com/elvisjunior73-rgb/nelvis-sms && cd nelvis-sms && ./install.sh
   ```

   The script prints the code of the web page. Put an HTTPS reverse proxy in front of `127.0.0.1:8085`.
2. Build the app: with a JDK and the Android SDK, run `android/build-apk.sh`. Each run of the tests on GitHub also builds one (Actions, last run, Artifacts). That copy is signed with a throwaway key: fine for a try, but build your own to be able to update it.
3. Install it on the phone (Android 8 or later), type the address of your server, and approve the code shown on the web page.

## Use

```sh
curl https://sms.example.com/api/messages -H "Authorization: Bearer $SMS_SEND_KEY" -H "Content-Type: application/json" \
  -d '{"key": "order-1042", "number": "+33199001234", "message": "Your order is ready"}'
```

`GET /api/messages/<id>` (with the admin code) gives the state: `queued`, `claimed`, `sent`, `delivered` or `failed`.

## Limits

- One SMS per message: 67 characters, accents included.
- 30 SMS an hour by default. Operators can block a SIM card used for bulk sending: check your contract.
- The phone must stay on, with a network. Some brands stop background apps: exclude NELVIS SMS from battery saving.
- The web page and the app are in French. Translations are welcome.
- The server is tested automatically. The app comes from one used on a real Samsung phone, but this public edition has not been tested on many models: tell us what works.

Write only to people who agreed, and say who you are.

Licence: [AGPL-3.0](LICENSE). [Free and paid](COMMERCIAL.md) · [Contributing](CONTRIBUTING.md) · [Security](SECURITY.md)
