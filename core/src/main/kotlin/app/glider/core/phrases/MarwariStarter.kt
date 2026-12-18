package app.glider.core.phrases

/**
 * A starter phrasebook for Marwari speakers: common words, and everyday requests with the task
 * each one runs. Marwari differs by region (Jodhpur, Bikaner, Shekhawati, Nagaur…), so every
 * entry is marked as a starter until the family checks it, and they fix or delete what their
 * person says differently. Spellings follow how Marwari is usually written in Devanagari, which
 * is close to what a Hindi recognizer writes for it.
 */
object MarwariStarter {
    private fun word(said: String, means: String, note: String) =
        Phrase(said.split('|').map(String::trim), means, Phrase.Kind.WORD, note, starter = true)

    private fun request(said: String, means: String) =
        Phrase(said.split('|').map(String::trim), means, Phrase.Kind.REQUEST, starter = true)

    val words: List<Phrase> = listOf(
        // People and pronouns
        word("म्हैं|म्हूं", "मैं", "I"),
        word("म्हने|मनै", "मुझे", "to me"),
        word("म्हारो|म्हारी|म्हारा", "मेरा", "my"),
        word("थे", "आप", "you, respectful"),
        word("थूं", "तू", "you, familiar"),
        word("थाने|थानै|थनै", "आपको", "to you"),
        word("थारो|थारी|थारा", "आपका", "your"),
        word("आपां", "हम", "we, you and I"),
        word("म्हे", "हम", "we"),
        word("बो|वो", "वह", "he, she, that"),
        word("बीं|उण", "उस", "that one"),
        word("ईं|इण", "इस", "this one"),
        word("यो|ओ", "यह", "this"),
        word("कुण", "कौन", "who"),
        // Family
        word("छोरो|छोरा", "बेटा", "son, boy"),
        word("छोरी|छोरियां", "बेटी", "daughter, girl"),
        word("टाबर", "बच्चे", "children"),
        word("बीनणी", "बहू", "daughter-in-law"),
        word("जंवाई|जवांई", "दामाद", "son-in-law"),
        word("बाईसा", "बहन / बेटी", "sister or daughter, with respect"),
        word("भाभीसा", "भाभी", "brother's wife, with respect"),
        word("दादीसा", "दादी", "grandmother"),
        word("बापू|बापूजी|बापजी", "पिताजी", "father"),
        word("माजीसा|मां सा", "माँ", "mother, with respect"),
        word("घरआळा|घरवाळा", "पति", "husband"),
        word("घरआळी|घरवाळी", "पत्नी", "wife"),
        word("सासू", "सास", "mother-in-law"),
        word("ससुरो", "ससुर", "father-in-law"),
        word("भायलो|भायला", "दोस्त", "friend"),
        // Questions
        word("कांई|काईं", "क्या", "what"),
        word("कठे", "कहाँ", "where"),
        word("अठे", "यहाँ", "here"),
        word("बठे|वठे", "वहाँ", "there"),
        word("कद", "कब", "when"),
        word("क्यूं", "क्यों", "why"),
        word("कियां|किंया|कैयां", "कैसे", "how"),
        word("कितरो|कित्तो", "कितना", "how much"),
        word("कितरा|कित्ता", "कितने", "how many"),
        // Yes, no and manners
        word("कोनी|कोनि", "नहीं", "no, not"),
        word("हां सा|हांजी", "हाँ जी", "yes, politely"),
        word("हुकम", "जी", "a respectful word, also yes"),
        word("खम्मा घणी|घणी खम्मा", "नमस्ते", "a respectful greeting"),
        word("राम राम सा", "राम राम", "a greeting"),
        word("जी सा", "जी", "yes, with respect"),
        // Doing
        word("दयो|दीजो|देवो", "दो", "give, or please do it"),
        word("कर दयो", "कर दो", "please do it"),
        word("लगा दयो", "लगा दो", "please put on or call"),
        word("मिला दयो", "मिला दो", "please connect the call"),
        word("चला दयो", "चला दो", "please play"),
        word("सुणा दयो|सुणाओ", "सुना दो", "please play, let me hear"),
        word("सुणो", "सुनो", "listen"),
        word("बोलो|बोल", "बोलो", "say, speak"),
        word("खोल दयो", "खोल दो", "please open"),
        word("बंद कर दयो", "बंद कर दो", "please close or turn off"),
        word("बांच दयो|बांचो", "पढ़ दो", "please read aloud"),
        word("लिख दयो", "लिख दो", "please write"),
        word("भेज दयो", "भेज दो", "please send"),
        word("देखो|देख", "देखो", "look"),
        word("आवो|आओ", "आओ", "come"),
        word("जावो", "जाओ", "go"),
        word("ल्यावो|ल्या दयो", "लाओ", "bring"),
        word("हो ग्यो|होग्यो", "हो गया", "it is done"),
        word("कोनी हुयो", "नहीं हुआ", "it did not happen"),
        word("पाछो", "फिर से / वापस", "again, or back"),
        word("ऊंचो|ऊंची", "ऊँचा / तेज़", "higher, louder"),
        word("नीचो|नीची|धीमी", "धीमा / कम", "lower, softer"),
        word("बधा दयो", "बढ़ा दो", "please increase"),
        word("घटा दयो", "घटा दो", "please decrease"),
        // Time
        word("अबार|अबे", "अभी", "now"),
        word("पछै|पाछै", "बाद में", "later, then"),
        word("काल", "कल", "yesterday or tomorrow"),
        word("परसूं", "परसों", "day after tomorrow or before yesterday"),
        word("सवेरे|दिनूगे", "सुबह", "morning"),
        word("सांझ|सिंझ्या", "शाम", "evening"),
        word("बखत|टैम", "समय", "time"),
        word("बजग्या|बजग्यो", "बजे", "o'clock"),
        // Things
        word("गाणो|गाणा", "गाना", "song"),
        word("खबरां|समाचार", "समाचार", "news"),
        word("बत्ती", "लाइट", "light"),
        word("उजाळो", "रोशनी / ब्राइटनेस", "light, screen brightness"),
        word("आवाज", "आवाज़ / वॉल्यूम", "voice, volume"),
        word("घणो|घणी", "बहुत", "very, a lot"),
        word("थोड़ो|थोड़ी", "थोड़ा", "a little"),
        word("जोर सूं", "ज़ोर से", "loudly"),
        word("हौळे|हौळे-हौळे", "धीरे", "slowly, softly"),
        word("चोखो|चोखी", "अच्छा", "good"),
        word("माड़ो|माड़ी", "बुरा", "bad"),
    )

    val requests: List<Phrase> = listOf(
        request("बेटा ने फोन लगा दयो|छोरा ने फोन लगा दयो", "Call beta"),
        request("बीनणी ने फोन लगा दयो", "Call बीनणी"),
        request("वीडियो कॉल लगा दयो|वीडियो फोन लगा दयो", "Make a WhatsApp video call; ask who to call"),
        request("फोन लगा दयो|फोन मिला दयो", "Make a phone call; ask who to call"),
        request("भजन सुणा दयो|भजन लगा दयो|भजन चला दयो", "Play bhajans on YouTube"),
        request("गाणा सुणा दयो|गाणा लगा दयो|पुराणा गाणा लगा दयो", "Play old Hindi songs on YouTube"),
        request("समाचार लगा दयो|खबरां सुणा दयो", "Play today's Hindi news on YouTube"),
        request("आवाज ऊंची कर दयो|आवाज बधा दयो|जोर सूं कर दयो", "Turn the volume up"),
        request("आवाज धीमी कर दयो|आवाज कम कर दयो|आवाज घटा दयो", "Turn the volume down"),
        request("बत्ती जळा दयो|टॉर्च चालू कर दयो|बत्ती चालू कर दयो", "Turn on the flashlight"),
        request("बत्ती बुझा दयो|टॉर्च बंद कर दयो|बत्ती बंद कर दयो", "Turn off the flashlight"),
        request("उजाळो बधा दयो|स्क्रीन चमका दयो", "Make the screen brighter"),
        request("उजाळो कम कर दयो", "Make the screen dimmer"),
        request("कितरा बजग्या|टैम कांई हुयो", "Say what time it is now"),
        request("आज कांई तारीख है|आज कांई वार है", "Say today's date and day"),
        request("मौसम कियां है|आज मौसम कांई है", "Say today's weather"),
        request("व्हाट्सएप खोल दयो", "Open WhatsApp"),
        request("यूट्यूब खोल दयो", "Open YouTube"),
        request("कुण फोन कर्यो हो|किण फोन कर्यो", "Open the Phone app's recent calls and say who called last"),
        request("नयो मैसेज बांच दयो|मैसेज बांच दयो|मैसेज पढ़ दयो", "Read the newest WhatsApp message aloud"),
        request("फोटो खींच दयो|फोटू खींचो", "Open the camera"),
        request("अलारम लगा दयो", "Set an alarm; ask what time"),
        request("पाछो जावो|पाछा चालो", "Go back"),
    )

    val all: List<Phrase> get() = requests + words
}
