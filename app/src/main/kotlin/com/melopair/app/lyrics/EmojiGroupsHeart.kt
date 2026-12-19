package com.melopair.app.lyrics

/**
 * Love, heartbreak, affection and body vocabulary for the lyric emoji engine.
 *
 * Keywords are lowercase and matched against a whole lyric word (see
 * [LyricEmojiMapper.enrichLine]); Hindi is given in Romanized, Devanagari and
 * Punjabi Gurmukhi spellings so mixed-language lyrics all resolve.
 */
internal val emojiGroupsHeart: List<EmojiGroup> = listOf(
    EmojiGroup("❤️", listOf("love", "loves", "loving", "loved", "lovely", "pyaar", "pyar", "prem", "preet", "ishq", "इश्क", "इश्क़", "ਪਿਆਰ", "ਇਸ਼ਕ", "luv", "ily")),
    EmojiGroup("💔", listOf("heartbreak", "heartbroken", "broken", "breakup", "break", "judai", "judaai", "bichhad", "toot", "toota", "tooti", "tut", "टूट", "ਟੁੱਟ", "shattered", "bruised")),
    EmojiGroup("💘", listOf("crush", "arrow", "cupid", "obsession", "deewana", "deewani", "दीवाना", "ਦੀਵਾਨਾ", "crazy", "mad", "infatuated", "fida", "फिदा", "ਫ਼ਿਦਾ")),
    EmojiGroup("💖", listOf("darling", "honey", "sweetheart", "jaanu", "jaana", "sanam", "sahiba", "सनम", "ਸਨਮ", "babe", "babydoll", "sohniye", "ਸੋਹਣੀਏ", "सोनिया")),
    EmojiGroup("💓", listOf("heartbeat", "dhadkan", "dhak", "धड़कन", "ਦਿਲ", "dil", "heart", "seene", "सीने", "beat", "pulse", "dhadakte")),
    EmojiGroup("💕", listOf("together", "always", "forever", "hamesha", "सदा", "sada", "ਹਮੇਸ਼ਾ", "promise", "waada", "waade", "वादा", "ਵਾਅਦਾ", "vafaa", "वफ़ा")),
    EmojiGroup("💞", listOf("soulmate", "soul", "rooh", "रूह", "ਰੂਹ", "twin", "destiny", "kismat", "किस्मत", "ਕਿਸਮਤ", "naseeb", "नसीब", "ਨਸੀਬ")),
    EmojiGroup("💌", listOf("kiss", "kisses", "kissing", "chumma", "चुम्मा", "ਚੁੰਮਾ", "lips", "hoth", "होंठ", "ਹੋਠ", "lip", "mwah")),
    EmojiGroup("🫂", listOf("hug", "hugs", "hugging", "embrace", "bahon", "baahon", "बाहों", "ਬਾਹਾਂ", "comfort", "gale", "गले", "ਗਲੇ")),
    EmojiGroup("🎀", listOf("blush", "blushing", "shy", "sharm", "शरम", "ਝਿਜਕ", "cute", "sweet", "adore", "adorable", "pyaari", "प्यारी")),
    EmojiGroup("💐", listOf("beautiful", "gorgeous", "sundar", "सुंदर", "ਸੁੰਦਰ", "haseen", "हसीन", "pretty", "stunning", "kudi", "kudiye", "कुड़ी", "ਹੁਸੀਨ")),
    EmojiGroup("🍒", listOf("flirty", "wink", "teasing", "nakhre", "नखरे", "ਨਖਰੇ", "cutie", "pookie", "jaaneman", "जानेमन", "ਜਾਨੇਮਨ")),
    EmojiGroup("💌", listOf("letter", "message", "chitthi", "चिट्ठी", "ਚਿੱਠੀ", "wrote", "likha", "लिखा", "ਸੁਨੇਹਾ", "sandesh", "संदेश", "ਨੋਟ")),
    EmojiGroup("🌹", listOf("rose", "roses", "gulaab", "gulab", "गुलाब", "ਗੁਲਾਬ", "phool", "फूल", "ਫੁੱਲ", "flower", "flowers")),
    EmojiGroup("🥀", listOf("wilted", "murjhaya", "मुरझाया", "ਕੁਮਲਾਇਆ", "fade", "fades", "fading", "khatam", "खत्म", "ਖ਼ਤਮ", "over", "end")),
    EmojiGroup("💍", listOf("marry", "marriage", "shaadi", "शादी", "ਵਿਆਹ", "wedding", "sagaai", "सगाई", "mangni", "मंगनी", "wife", "husband", "dulhan", "दुल्हन")),
    EmojiGroup("👑", listOf("queen", "king", "rani", "raja", "रानी", "राजा", "ਰਾਣੀ", "ਰਾਜਾ", "crown", "taj", "ताज", "ਤਾਜ", "royal", "badshah", "बादशाह")),
    EmojiGroup("👼", listOf("angel", "farishta", "फरिश्ता", "ਫ਼ਰਿਸ਼ਤਾ", "pure", "masoom", "मासूम", "ਮਾਸੂਮ", "innocent", "noor", "नूर", "ਨੂਰ")),
    EmojiGroup("🤞", listOf("hope", "hoping", "ummeed", "उम्मीद", "ਉਮੀਦ", "wish", "wishes", "dua", "दुआ", "ਦੁਆ", "pray", "praying")),
    EmojiGroup("🕊️", listOf("bless", "blessed", "blessing", "rab", "रब", "ਰੱਬ", "khuda", "खुदा", "ਖ਼ੁਦਾ", "bhagwan", "भगवान", "waheguru", "ਵਾਹਿਗੁਰੂ")),
    EmojiGroup("🫶", listOf("thank", "thanks", "thankyou", "shukriya", "शुक्रिया", "ਧੰਨਵਾਦ", "grateful", "meherbani", "मेहरबानी", "ਮਿਹਰਬਾਨੀ")),
    EmojiGroup("💐", listOf("gift", "tohfa", "तोहफा", "ਤੋਹਫ਼ਾ", "surprise", "celebrate", "mubarak", "मुबारक", "ਮੁਬਾਰਕ", "congrats", "badhai", "बधाई")),
    EmojiGroup("💗", listOf("miss", "missing", "missed", "yaad", "yaadein", "याद", "यादें", "ਯਾਦ", "remember", "memory", "memories")),
    EmojiGroup("💧", listOf("cry", "crying", "cried", "tears", "aansu", "आंसू", "ਅੱਥਰੂ", "rona", "रोना", "ਰੋਣਾ", "sob", "weep")),
    EmojiGroup("🌧️", listOf("sobbing", "bawling", "devastated", "barbaad", "बर्बाद", "ਬਰਬਾਦ", "ruined", "wrecked", "destroyed", "tabaah", "तबाह")),
    EmojiGroup("🌫️", listOf("sad", "sadness", "dukhi", "दुखी", "ਦੁਖੀ", "unhappy", "hopeless", "nirash", "निराश", "udaas", "उदास", "ਉਦਾਸ")),
    EmojiGroup("🍂", listOf("regret", "regrets", "sorry", "maaf", "माफ", "ਮਾਫ਼", "galti", "गलती", "ਗ਼ਲਤੀ", "forgive", "mistake")),
    EmojiGroup("🙏", listOf("pleading", "please", "begging", "minnat", "मिन्नत", "ਮਿੰਨਤ", "helpless", "majboor", "मजबूर", "ਮਜਬੂਰ")),
    EmojiGroup("🥀", listOf("pain", "pains", "dard", "दर्द", "ਦਰਦ", "hurt", "hurts", "hurting", "takleef", "तकलीफ", "ਤਕਲੀਫ਼", "suffering")),
    EmojiGroup("🩹", listOf("heal", "healing", "healed", "bandage", "marham", "मरहम", "ਮਰਹਮ", "scar", "scars", "recover", "recovery")),
    EmojiGroup("🌑", listOf("dark", "darkness", "andhera", "अंधेरा", "ਹਨੇਰਾ", "empty", "khaali", "खाली", "ਖਾਲੀ", "void", "lonely", "loneliness")),
    EmojiGroup("🚶", listOf("alone", "akela", "अकेला", "ਇਕੱਲਾ", "walking", "chalte", "चलते", "ਚੱਲਦੇ", "away", "dur", "दूर", "ਦੂਰ")),
    EmojiGroup("💧", listOf("drop", "drops", "boond", "बूंद", "ਬੂੰਦ", "drip", "dripping", "wet", "geela", "गीला", "ਗਿੱਲਾ")),
    EmojiGroup("🫥", listOf("invisible", "ghayab", "गायब", "ਗ਼ਾਇਬ", "disappeared", "kho", "खो", "ਖੋ", "vanished", "gum", "गुम", "ਗੁਮ")),
    EmojiGroup("🌫️", listOf("silent", "silence", "chup", "चुप", "ਚੁੱਪ", "mute", "khamosh", "खामोश", "ਖ਼ਾਮੋਸ਼", "quiet", "speechless")),
    EmojiGroup("🤍", listOf("pure", "saccha", "सच्चा", "ਸੱਚਾ", "true", "sach", "सच", "ਸੱਚ", "honest", "sacha", "sachy")),
    EmojiGroup("🫀", listOf("chest", "seena", "सीना", "ਸੀਨਾ", "jigar", "जिगर", "ਜਿਗਰ", "core", "inside")),
    EmojiGroup("👀", listOf("eyes", "eye", "aankhein", "aankh", "आंख", "आँख", "ਅੱਖ", "naina", "नैन", "ਨੈਣ", "dekh", "देख", "ਨਜ਼ਰ")),
    EmojiGroup("👁️", listOf("stare", "staring", "gaze", "nigah", "निगाह", "ਨਿਗਾਹ", "watching", "dekha", "देखा", "ਦੇਖਿਆ")),
    EmojiGroup("🧠", listOf("mind", "dimag", "दिमाग", "ਦਿਮਾਗ", "thoughts", "soch", "सोच", "ਸੋਚ", "think", "thinking", "socha")),
    EmojiGroup("👄", listOf("mouth", "baat", "बात", "ਬਾਤ", "talk", "talking", "bol", "बोल", "ਬੋਲ", "words", "shabd", "शब्द")),
    EmojiGroup("✋", listOf("stop", "ruk", "रुक", "ਰੁਕ", "halt", "enough", "bas", "बस", "ਬਸ", "wait", "thahar", "ठहर")),
    EmojiGroup("🤝", listOf("friend", "friends", "dost", "दोस्त", "ਦੋਸਤ", "yaar", "यार", "ਯਾਰ", "brother", "bhai", "भाई", "ਭਾਈ")),
    EmojiGroup("👏", listOf("clap", "clapping", "shabaash", "शाबाश", "ਸ਼ਾਬਾਸ਼", "applause", "waah", "वाह", "ਵਾਹ", "bravo")),
)
