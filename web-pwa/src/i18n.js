// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

export const TRANSLATIONS = {
  en: {
    keyChanged: "The security key of {name} changed. If you did not expect this, check it with them in person.",
    keyWaiting: "A different security key arrived for {name}. It was not used, and messages still go to the old key. If they really changed it, scan their QR code.",
    keyRefused: "A packet with a different security key arrived for {name}. It was not used.",
    chatMoved: "{name} has a new ID. The old one confirmed it, so this chat goes on here.",
    chatMovedNewKey: "{name} has a new security key. The old key confirmed it, so this chat goes on here.",
    sosUnconfirmed: "(identity not confirmed)",
    oldAddress: "This chat used an old address, so nothing can be sent from it. Start a new chat with {name}.",
    oldAddressNoName: "This chat may use an old address, so nothing can be sent from it now. Start a new chat with the person's username.",
    addressUnproven: "The app of {name} uses an old address that could not be confirmed, so nothing is sent. Ask them to close and reopen PulseMesh.",
    addressUnsure: "{name} has not been heard at this address yet. Messages may arrive only after they reopen PulseMesh.",
    appName: "PulseMesh",
    subtitleOffGrid: "v2.4.9 Web & iPhone PWA • Self-Healing Double Ratchet • WebRTC Opus",
    tabMap: "Map",
    tabChats: "Chats",
    tabVoice: "Voice",
    tabSettings: "Settings",
    nodesToggle: "Peers",
    setupTitle: "PulseMesh v2.4.9 Quick Setup & Account",
    setupSubtitle: "Official iPhone PWA, Desktop & Wi-Fi Direct Mesh Node",
    quickSetupTab: "1. Quick Setup",
    usernameTab: "2. @username (Optional)",
    iphoneGuideTab: "3. iPhone & SSL CA",
    callsignLabel: "Operator Callsign",
    channelPassphraseLabel: "Mesh Channel Passphrase (matches team)",
    privacyLabel: "GPS Privacy",
    privacyExact: "EXACT GPS",
    privacyCoarse: "COARSE (~1 km)",
    privacyOff: "OFF (Stealth)",
    themeLabel: "Theme",
    themeDark: "Dark Frutiger Aero",
    themeLight: "Daylight Aero",
    languageLabel: "Language / Γλώσσα",
    enterNodeBtn: "Enter PulseMesh Node",
    skipSetupBtn: "Continue Without Setup",
    usernameOptionalTitle: "Optional (Recommended): Sign Up or Log In (@username)",
    usernameOptionalNote:
      "You can use PulseMesh completely anonymously offline. Choose Sign Up to create a new @username or Log In to unlock an existing account.",
    modeReserveBtn: "Sign Up",
    modeRecoverBtn: "Log In",
    usernameInputLabel: "@username (3-24 chars)",
    pinInputLabel: "Strong Passphrase (12+ chars) or PMRK-... Key",
    claimSubmitBtn: "Sign Up",
    signInSubmitBtn: "Log In",
    sosBtn: "SOS",
    pingBtn: "PING",
    mapExportGpx: "Export GPX",
    mapRulerToggle: "Ruler",
    mapLayerDark: "Dark",
    mapLayerTopo: "Topo",
    mapLayerRadar: "Radar",
    mapDropHint: "Tap map to place waypoint or measure ruler leg",
    chatsTitle: "Encrypted Mesh Threads",
    newDmPlaceholder: "DM @username or 0xNodeId...",
    chatInputPlaceholder: "Type E2EE message...",
    sendBtn: "Send",
    peersOnlineTitle: "Live Mesh Peers",
    voiceHubTitle: "Voice Hub & Walkie-Talkie Deck",
    callPeerBtn: "WebRTC Call",
    pttHoldBtn: "HOLD TO TALK (PTT)",
    pttSpeakClipBtn: "Speak Clip (HTTP Mic fallback)",
    acousticTitle: "Acoustic 50-baud FSK (Experimental, ~6 B/s, Pairing & Key Verify)",
    acousticPlaceholder: "Short air-gap message (max 72 chars)...",
    acousticTxBtn: "Chirp V2 Encrypted",
    acousticSosBtn: "Acoustic SOS",
    acousticRxOff: "Acoustic RX: OFF",
    acousticRxOn: "Acoustic RX: LISTENING",
    iosPushTitle: "iOS 16.4+ & Desktop Web Push (VAPID)",
    iosPushHint:
      "On iPhone/iPad: tap Share -> Add to Home Screen first, then enable Web Push for background notifications.",
    enablePushBtn: "Enable Background Web Push",
    disablePushBtn: "Disable Web Push",
    iosCaTitle: "Pinned 30-Day Local TLS Leaf Certificate & Portal Token",
    iosCaSummary: "Why PulseMesh uses a short-lived pinned leaf certificate",
    downloadCaBtn: "Inspect Leaf Cert (.DER)",
    apkBeamTitle: "Offline P2P APK Beaming (Zero Internet)",
    apkBeamBtn: "Download Android APK",
    apkBeamShaMissing: "Host hotspot active; connect to Android host to beam APK.",
    purgeBotsBtn: "Purge Phantom / Stale Peers",
    settingsAccountBtn: "Account & @username",
    settingsWizardBtn: "Open Quick Setup"
  },
  el: {
    keyChanged: "Το κλειδί ασφαλείας του {name} άλλαξε. Αν δεν το περιμένατε, επιβεβαιώστε το από κοντά.",
    keyWaiting: "Ήρθε διαφορετικό κλειδί ασφαλείας για {name}. Δεν χρησιμοποιήθηκε και τα μηνύματα πηγαίνουν ακόμη στο παλιό. Αν το άλλαξε πράγματι, σαρώστε τον κωδικό QR του.",
    keyRefused: "Ήρθε πακέτο με διαφορετικό κλειδί ασφαλείας για {name}. Δεν χρησιμοποιήθηκε.",
    chatMoved: "Ο χρήστης {name} έχει νέο αναγνωριστικό. Το παλιό το επιβεβαίωσε, οπότε η συνομιλία συνεχίζεται εδώ.",
    chatMovedNewKey: "Ο χρήστης {name} έχει νέο κλειδί ασφαλείας. Το παλιό κλειδί το επιβεβαίωσε, οπότε η συνομιλία συνεχίζεται εδώ.",
    sosUnconfirmed: "(η ταυτότητα δεν επιβεβαιώθηκε)",
    oldAddress: "Αυτή η συνομιλία χρησιμοποιούσε παλιά διεύθυνση, οπότε δεν μπορεί να σταλεί τίποτα από εδώ. Ξεκινήστε νέα συνομιλία με {name}.",
    oldAddressNoName: "Αυτή η συνομιλία ίσως χρησιμοποιεί παλιά διεύθυνση, οπότε τώρα δεν μπορεί να σταλεί τίποτα από εδώ. Ξεκινήστε νέα συνομιλία με το όνομα χρήστη του ατόμου.",
    addressUnproven: "Η εφαρμογή του χρήστη {name} χρησιμοποιεί παλιά διεύθυνση που δεν επιβεβαιώθηκε, οπότε δεν στέλνεται τίποτα. Ζητήστε του να κλείσει και να ανοίξει ξανά το PulseMesh.",
    addressUnsure: "Ο χρήστης {name} δεν έχει ακουστεί ακόμη σε αυτή τη διεύθυνση. Τα μηνύματα ίσως φτάσουν μόνο αφού ανοίξει ξανά το PulseMesh.",
    appName: "PulseMesh",
    subtitleOffGrid: "v2.4.9 Web & iPhone PWA • Double Ratchet • WebRTC Opus",
    tabMap: "Χάρτης",
    tabChats: "Μηνύματα",
    tabVoice: "Φωνή",
    tabSettings: "Ρυθμίσεις",
    nodesToggle: "Κόμβοι",
    setupTitle: "Ρύθμιση PulseMesh v2.4.9 & Λογαριασμός",
    setupSubtitle: "Επίσημο iPhone PWA, Desktop & Κόμβος Wi-Fi Direct",
    quickSetupTab: "1. Γρήγορη Ρύθμιση",
    usernameTab: "2. @username (Προαιρετικό)",
    iphoneGuideTab: "3. iPhone & SSL CA",
    callsignLabel: "Κωδικός Κλήσης (Callsign)",
    channelPassphraseLabel: "Κωδικός Καναλιού Mesh (κοινός στην ομάδα)",
    privacyLabel: "Απόρρητο GPS",
    privacyExact: "ΑΚΡΙΒΕΣ GPS",
    privacyCoarse: "ΚΑΤΑ ΠΡΟΣΕΓΓΙΣΗ (~1 km)",
    privacyOff: "ΚΛΕΙΣΤΟ (Stealth)",
    themeLabel: "Θέμα",
    themeDark: "Σκοτεινό Frutiger Aero",
    themeLight: "Φωτεινό Aero",
    languageLabel: "Γλώσσα / Language",
    enterNodeBtn: "Είσοδος στον Κόμβο PulseMesh",
    skipSetupBtn: "Συνέχεια Χωρίς Ρύθμιση",
    usernameOptionalTitle: "Προαιρετικό (Προτείνεται): Εγγραφή ή Σύνδεση (@username)",
    usernameOptionalNote:
      "Μπορείτε να χρησιμοποιήσετε το PulseMesh ανώνυμα εκτός σύνδεσης. Επιλέξτε Εγγραφή για νέο @username ή Σύνδεση για υπάρχοντα λογαριασμό.",
    modeReserveBtn: "Εγγραφή",
    modeRecoverBtn: "Σύνδεση",
    usernameInputLabel: "@username (3-24 χαρακτήρες)",
    pinInputLabel: "Ισχυρός Κωδικός (12+ χαρ.) ή Κλειδί PMRK-...",
    claimSubmitBtn: "Εγγραφή",
    signInSubmitBtn: "Σύνδεση",
    sosBtn: "SOS",
    pingBtn: "PING",
    mapExportGpx: "Εξαγωγή GPX",
    mapRulerToggle: "Χάρακας",
    mapLayerDark: "Σκοτεινό",
    mapLayerTopo: "Τοπογραφικό",
    mapLayerRadar: "Ραντάρ",
    mapDropHint: "Πατήστε στον χάρτη για σημείο ή μέτρηση απόστασης",
    chatsTitle: "Κρυπτογραφημένες Συνομιλίες Mesh",
    newDmPlaceholder: "DM @username ή 0xNodeId...",
    chatInputPlaceholder: "Γράψτε μήνυμα E2EE...",
    sendBtn: "Αποστολή",
    peersOnlineTitle: "Ενεργοί Κόμβοι Mesh",
    voiceHubTitle: "Κέντρο Φωνής & Ασύρματος PTT",
    callPeerBtn: "Κλήση WebRTC",
    pttHoldBtn: "ΚΡΑΤΗΣΤΕ ΓΙΑ ΟΜΙΛΙΑ (PTT)",
    pttSpeakClipBtn: "Ηχητικό Κλιπ (HTTP Mic)",
    acousticTitle: "Ακουστικό 50-baud FSK (Πειραματικό, ~6 B/s, Ζεύξη & Επαλήθευση)",
    acousticPlaceholder: "Σύντομο ακουστικό μήνυμα (έως 72 χαρ.)...",
    acousticTxBtn: "Εκπομπή V2 E2EE",
    acousticSosBtn: "Ακουστικό SOS",
    acousticRxOff: "Ακουστική Λήψη: OFF",
    acousticRxOn: "Ακουστική Λήψη: ΕΝΕΡΓΗ",
    iosPushTitle: "Ειδοποιήσεις Web Push iOS 16.4+ & Desktop (VAPID)",
    iosPushHint:
      "Σε iPhone/iPad: πατήστε Κοινή χρήση -> Προσθήκη στην Οθόνη Αφετηρίας πρώτα και μετά ενεργοποιήστε το Web Push.",
    enablePushBtn: "Ενεργοποίηση Web Push",
    disablePushBtn: "Απενεργοποίηση Web Push",
    iosCaTitle: "Πιστοποιητικό TLS 30 Ημερών & Token Συνεδρίας Πύλης",
    iosCaSummary: "Γιατί το PulseMesh χρησιμοποιεί βραχύβιο leaf πιστοποιητικό με αποτύπωμα",
    downloadCaBtn: "Έλεγχος Πιστοποιητικού (.DER)",
    apkBeamTitle: "Μεταφορά Android APK Εκτός Σύνδεσης (P2P)",
    apkBeamBtn: "Λήψη Android APK",
    apkBeamShaMissing: "Συνδεθείτε σε Android Hotspot για λήψη APK.",
    purgeBotsBtn: "Εκκαθάριση Παλιών Κόμβων",
    settingsAccountBtn: "Λογαριασμός & @username",
    settingsWizardBtn: "Άνοιγμα Οδηγού Ρύθμισης"
  }
};

let currentLang = "en";

export function setLanguage(lang) {
  currentLang = lang === "el" ? "el" : "en";
  if (typeof document !== "undefined") {
    document.documentElement.lang = currentLang;
    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const k = el.getAttribute("data-i18n");
      if (k) el.textContent = t(k);
    });
    document.querySelectorAll("[data-i18n-placeholder]").forEach((el) => {
      const k = el.getAttribute("data-i18n-placeholder");
      if (k) el.setAttribute("placeholder", t(k));
    });
  }
  return currentLang;
}

export function getLanguage() {
  return currentLang;
}

export function t(key) {
  const dict = TRANSLATIONS[currentLang] || TRANSLATIONS.en;
  return dict[key] || TRANSLATIONS.en[key] || key;
}
