package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import org.junit.Assert.*
import org.junit.Test

class CriticalTest {
    @Test fun buttonsThatCannotBeTakenBackAreFound() {
        for (label in listOf("Send", "SEND", "Send message", "Send money", "Send me 50 dollars", "Pay \u20aa269", "Buy now", "Place your order", "Delete", "Delete 3 items", "Post", "Submit", "Book now", "Call", "Call Dana Levi",
            "Pay \u20aa1,234.50 with Visa", "Confirm & pay", "Place order \u00b7 $23.40", "Order now \u20aa89", "Order for $20", "Book now for tonight", "Buy 3 pizzas and get one for free",
            "Post comment", "Post your reply", "Book appointment", "Book a table", "Confirm reservation", "Order again", "Remove account", "Order 2 items", "Subscribe now", "Complete purchase",
            "Reserve a table", "Confirm transfer", "Reset all settings", "Book a table for two at eight", "Check out", "Transfer",
            // Such a word can stand anywhere in a short name.
            "Agree and pay", "Continue to pay", "Proceed to payment", "Go to checkout", "1-tap buy", "Withdraw", "Close account", "Yes, delete it", "Permanently delete",
            "Tap to call", "Dial", "Redial", "Install", "Download and install", "Approve", "Yes, remove it", "Continue and post", "Place my order", "Start video call", "Yes, reset", "Complete my purchase", "Ready? Go to checkout", "Done? Tap to pay", "Sure? Permanently delete",
            "Log out & delete my account", "Log out and delete my account", "Leave & delete this group chat", "Clear cache & reset all settings", "Cancel trip & delete my booking",
            "הזמינו עכשיו", "בצעו הזמנה", "התקשרו עכשיו", "רכשו עכשיו", "פרסמו", "אישור ההזמנה", "לאישור ההזמנה", "סיום ההזמנה", "ביטול המנוי", "סגירת החשבון", "לקופה", "מעבר לקופה", "בטל הזמנה",
            "Make a reservation", "Make an appointment", "Finish booking", "Schedule appointment", "Continue with PayPal", "Renew subscription", "Reorder", "Bid now", "Clear chat", "Clear chat history", "Start a call", "Reply to everyone",
            "השלם את ההזמנה", "השלם את ההזמנה ₪89", "סיים את ההזמנה", "בצע את התשלום", "השלם את התשלום", "בטל את המנוי", "בטל את ההזמנה", "קבע את התור", "סגור את החשבון", "לביצוע התשלום", "להשלמת ההזמנה", "לביטול ההזמנה", "לסגירת החשבון",
            "Cancel premium subscription", "Cancel dinner reservation", "Cancel upcoming trip", "Make one-time payment", "Complete hotel booking", "Renew annual subscription", "בטל את כל ההזמנות", "השלמת רכישת כרטיסים", "Yes, cancel", "כן, בטל", "Cancel anyway",
            "לבטל את ההזמנה", "לבטל מנוי", "לאשר את התשלום", "לסיים את ההזמנה", "להשלים את ההזמנה", "לסגור את החשבון", "לרכוש עכשיו", "להעביר כסף", "ביטול מינוי", "בטל את המינוי",
            "Cancel my Netflix premium subscription now", "Cancel all my upcoming hotel bookings", "Accept payment", "End subscription", "Cancel account", "Report and block", "Block Dana Levi from calling and texting you", "Get for $4.99",
            "Rent $3.99", "Place bet", "Sell all", "Cash out", "Accept ride", "Leave group", "Exit group", "יציאה מהקבוצה", "Add money", "Invest now", "Cancel Premium", "Cancel auto-renewal", "Cancel trial", "העברת כסף", "הזמנת כרטיסים", "הזמנת מונית", "הזמנת שולחן",
            "Get it for $4.99", "Unlock for $4.99", "Unlock for only US$4.99", "Join for $4.99/month", "Continue for $4.99", "Continue for 4.99 EUR", "Upgrade $4.99", "Get Premium $4.99/month", "שדרג ב-₪19.90", "Upgrade to Premium for $4.99 a month", "Unlock all features for $4.99 a month", "Unlock for USD 4.99", "Unlock for 4.99 dollars", "Unlock for Rs 99",
            "Download for $4.99", "Add protection for $4.99", "Switch to Pro for $4.99", "Remove ads for $1.99", "Boost for $5", "שדרגו ב-₪19.90", "המשיכו ב-₪19.90", "Schedule message", "Preorder now", "Authorize", "Set up autopay", "Turn on auto-renew", "Turn on auto-renewal", "Enable autopay", "Activate autopay", "Enroll in autopay", "Turn on automatic payments", "Set up automatic payments", "Enable recurring payments", "הוראת קבע", "הקמת הוראת קבע", "Set up direct debit", "Sign", "Adopt and sign", "Sign and continue", "Sign here", "קרא וחתום", "Go live", "Start live video", "Start live", "Start live stream", "Start live streaming", "Start live now", "Start live session", "Upgrade for Php 149", "Start broadcast", "Unmatch", "Turn on automatic renewal", "Set up auto payments", "Turn on auto-payments", "Set up recurring donation", "Turn on auto top-up", "Turn on auto-reload", "Set up auto-refill", "Turn on auto-deposit", "Enable auto-invest", "Sign transaction", "Sign with Face ID", "לחתימה", "לחתום", "Share live location", "Unfriend", "Tap to sign", "חתום", "Sign now", "Sign the contract", "E-sign", "Sign document", "Release funds", "Place trade", "Cancel card", "Move money", "Leave server",
            "Renew now", "Deposit $50", "Tip $5", "Charge $5", "Request money", "Wire money", "Leave chat", "Ban user", "Block", "Block user", "תרום עכשיו", "רוקן אשפה",
            "בצע העברה", "ביצוע העברה", "בצע את ההעברה", "לאישור ההעברה", "השלמת הרכישה", "השלם את הרכישה", "לסיום הרכישה", "סיום קנייה", "זימון תור", "ביטול תור", "בטל את התור", "השבה לכולם", "ביטול טיסה", "ביטול הנסיעה",
            "Make a transfer", "Make a donation", "Top up now", "Add funds", "Sell now", "Rent movie", "Request ride", "Request a car", "Clear all data", "Request a refund", "Cancel trip", "Cancel ticket", "Cancel 2 orders", "Cancel flight", "Format SD card", "Wipe data", "Clear storage", "Clear data",
            "Finish your purchase", "Finalize your order", "Make a call", "Place a call", "Make a purchase", "Move photo to trash", "Move conversation to trash", "Move 3 videos to trash", "Send all", "Reply all", "Authorize payment", "Authorise payment", "Move to trash", "Move 3 items to trash", "Move to Recycle Bin", "Start free trial", "Start 7-day free trial", "Start your 7-day free trial", "Proceed to secure payment", "Cancel membership", "Repost", "Make payment", "Make a payment", "Finish payment", "Complete booking", "Complete reservation", "Cancel reservation", "Cancel appointment",
            "Send $500 to Dana Levi from my checking account", "Send money to Dana Levi right now", "Send 500 to Dana Levi from my checking account",
            "Confirm and pay with Google Pay", "Agree and pay with Google Pay", "Review the terms and pay with your saved card", "Place order and pay with Google Pay", "Pay \u20aa89.00 to Wolt Enterprises Israel Ltd", "Delete all photos from this device"))
            assertTrue(label, Critical.of(label))
        for (label in listOf("שלח", "שליחה", "לתשלום", "אישור תשלום", "בצע תשלום", "המשך לתשלום", "הסר חשבון", "הזמן 2 פריטים", "שריין שולחן", "אשר העברה", "אישור מחיקה", "הזמן שולחן", "קבע תור", "המשך ושלם", "סיים ושלם", "אישור ותשלום", "תשלום", "לביצוע תשלום", "לסיום הזמנה", "להתקשר", "כן, הסר", "כן, הזמן", "התקנה", "התקן"))
            assertTrue(label, Critical.of(label))
    }

    /** Every label that 0.12.0 left to the user, and long ones that a later version missed. */
    @Test fun whatWasFoundBeforeIsStillFound() {
        val before = ("send resend publish tweet pay buy purchase donate checkout delete erase submit transfer unsubscribe order subscribe post remove discard reset book reserve confirm call " +
            "שלח שלחי שלחו שליחה שליחת לשלוח פרסם פרסמי פרסום לפרסם שלם שלמי שלמו לשלם לתשלום קנה קני קנו לקנות לקנייה רכוש לרכישה רכישה מחק מחקי מחקו מחיקה מחיקת למחוק " +
            "הגש הגשה להגיש העבר הזמן הזמיני להזמין להזמנה הסר הסרה להסיר איפוס אשר אשרי שריין התקשר חייג").split(' ') +
            ("check out|proceed to checkout|place order|place your order|order now|confirm order|confirm payment|confirm purchase|confirm pay|confirm and pay|continue to payment|" +
            "הזמן עכשיו|בצע הזמנה|ביצוע הזמנה|שליחת הזמנה|למעבר לתשלום|מעבר לתשלום|post now|post all|share now|empty trash|empty bin|factory reset|erase all data|" +
            "book now|book it|reserve now|confirm booking|place bid|apply now|call now|voice call|video call|audio call|הזמן מקום|שיחה קולית|שיחת וידאו|" +
            "Transfer $500 to Dana Levi from my checking account|Purchase Premium for 12 months at $59.99 per year|Subscribe for $9.99 per month after free trial|" +
            "Order now ₪89 and get it delivered by tomorrow|Book for $120 per night with free cancellation|Complete your purchase|Check out now|Check out with PayPal|Approve payment").split('|')
        for (label in before) assertTrue(label, Critical.of(label))
    }

    /** What stands before, behind or beside it doesn't change what a button does. A new exception for ordinary rows must not break this. */
    @Test fun aButtonIsFoundInEveryWording() {
        val before = listOf("", "Yes, ", "OK, ", "Tap to ", "Tap here to ", "Click to ", "Continue to ", "Proceed to ", "Agree and ", "Agree & ", "Save and ", "Verify and ", "Review and ", "I agree to the terms and ", "I agree, ", "Ready? ", "Are you sure? ")
        val acts = listOf("Pay", "Pay now", "Buy now", "Order", "Order now", "Place your order", "Book", "Book now", "Delete", "Delete account", "Submit", "Confirm", "Check out", "Subscribe", "Transfer", "Call", "Send money", "Remove", "Install", "Approve", "Purchase", "Cancel order", "שלם", "מחק", "הזמן עכשיו", "בצע הזמנה")
        val after = listOf("", " now", " ₪89", " ₪1,234.50", " 89 zł", " with Google Pay", " by card", " (2 items)", ", 14:30")
        val beside = listOf<(String) -> List<String>>({ listOf(it) }, { listOf("Visa 1234", it) }, { listOf(it, "89.00") }, { listOf("Pizza Margherita", it, "49.90") }, { listOf("Haircut with Dana Levi, $it, 14:30") })
        val missed = before.flatMap { b -> acts.flatMap { a -> after.flatMap { e -> beside.map { it(b + a + e) } } } }.filterNot(Critical::of)
        assertTrue("${missed.size} of them, such as ${missed.take(20)}", missed.isEmpty())
    }

    /** A question can stand in front of what the button does. */
    @Test fun aQuestionDoesNotHideAButton() {
        for (label in listOf("Are you sure? Delete", "Is that right? Confirm", "Did you finish? Submit", "Ready to order? Place order now", "Can't make it? Cancel booking", "האם למחוק? מחק", "Are you sure?\nDelete", "Photo\nReally delete? This can't be undone", "Photo\nActually delete? This can't be undone", "$4.99", "₪89", "89 ש״ח", "USD 5", "US$4.99", "CA$4.99", "A$4.99", "MX$4.99", "R$ 4,99", "$4.99/month", "$59.99 per year", "$5 a week", "₪19.90 לחודש", "₪19.90 בחודש", "US $4.99", "4,99 \$US", "4,99 $ US", "$4.99 monthly", "4,99 €/mois", "Pay$5", "99 SEK", "SEK 99.00", "SEK 99/month", "Sign up for $9.99", "Claim for $1.99", "Bid for $20", "Bid $20", "Resubscribe for $4.99", "Recharge ₪50", "Reload $25", "PHP 299.00", "Php 149/month"))
            assertTrue(label, Critical.of(listOf(label)))
        for (label in listOf("Are you sure? Go back", "Need help? Open settings", "TOP 10", "5 GB", "3 month", "7 day", "1 week", "Blue shirt $20", "Search for 5 minutes", "Leave a message", "Snooze for 10 min", "Pause for 15 min", "Set a timer for 5 min", "Start 14.30", "Try 5 times", "הזמנת חברים", "Total US$89", "89", "23.40", "Total ₪89", "Cancel download", "Blocked numbers", "Rental cars", "Complete profile", "פרטי הרכישה", "ההעברה שלי", "Start", "Start timer", "Make a list", "Cancel", "Finish setup", "Request desktop site", "Schedule", "Clear", "Clear search", "Continue with Google", "Continue to settings", "Agree and continue", "Save and close", "Go to call history", "Tap here to retry", "Review order history", "Did you pay?", "Case for iPhone, $12.99", "Shoes for men, $20", "Toys for kids\n$20")) assertFalse(label, Critical.of(listOf(label)))
    }

    /** What people write in a chat or a list says nothing about the row it stands in. */
    @Test fun aRowIsNoButtonBecauseOfItsText() {
        for (row in listOf(listOf("Mom", "Did you pay?", "09:14"), listOf("Dana", "can you send it", "12:30"), listOf("Dad", "please buy milk"), listOf("Inbox", "3"), listOf("Dana", "Yes, call me", "09:14"), listOf("Total", "₪89"), listOf("Family 2026", "please buy milk"), listOf("Dana", "please buy milk for ₪20", "09:14"), listOf("Mom", "did you pay ₪50?"), listOf("Dana", "Go and buy milk", "09:14"), listOf("Netflix", "Law and Order"), listOf("Mo", "please buy milk"), listOf("Pause for 15 min", "YouTube"), listOf("Blue shirt", "$20"), listOf("Wireless mouse", "$19.99", "Get it Monday"), listOf("Hoodie", "$45", "Join to save 10%"), listOf("Case for iPhone", "$12.99"), listOf("Start", "14.30"), listOf("אמא", "לך לסופר וקנה חלב"), listOf("אמא", "הגיע בריא ושלם", "09:14"), listOf("Nad", "please buy milk", "09:14"), listOf("Dana", "I will send it", "12.30"), listOf("Amazon", "Your order was delivered", "Tue"))) assertFalse("$row", Critical.of(row))
        for (row in listOf(listOf("$", "4.99"), listOf("USD", "5"), listOf("₪", "89"), listOf("$4.99", "per month"), listOf("Pay", "₪89"), listOf("₪89", "Pay now"), listOf("US$4.99", "Quick buy"), listOf("R$ 4,99", "Quick buy"), listOf("Pay$5", "Visa 1234"), listOf("Premium", "Unlock for $4.99"), listOf("Continue", "$4.99/month"), listOf("Upgrade", "$4.99"), listOf("Premium", "Continue", "$4.99"), listOf("Sign up", "$9.99/month"), listOf("Sign up $9.99"), listOf("Sign up · $9.99/month"), listOf("$4.99", "Upgrade"), listOf("Premium", "Start your plan", "$9.99/month"), listOf("Pro", "Get full access", "$4.99"), listOf("$9.99/month", "Start your plan"), listOf("Remove ads", "$1.99"), listOf("Download", "$4.99"), listOf("Agree and continue", "$49"), listOf("Premium", "Get it now", "$4.99"), listOf("Premium", "Join to unlock", "$4.99"), listOf("העברת כסף", "₪89"), listOf("Place", "order"), listOf("Send"), listOf("Agree and pay"), listOf("Agree and pay", "₪89"), listOf("₪10", "Tap to pay"),
            listOf("Yes, delete", "3 items"), listOf("Permanently delete", "3 items"), listOf("Agree and pay", "89 ש״ח"), listOf("Agree and pay", "89 NIS"), listOf("Agree and pay", "89 euros"), listOf("Agree and pay", "₪89 / month"), listOf("Agree and pay", "CHF 89 incl. VAT"),
            listOf("Agree and pay", "$9.99 per month"), listOf("Agree and pay", "$9.99/week"), listOf("Agree and pay", "89 ₪ לחודש"), listOf("Agree and pay", "AED 89"), listOf("Agree and pay", "Visa 1234"), listOf("Tap to pay", "Visa 1234"),
            listOf("Pay now?, Visa 1234"), listOf("Yes, delete", "This can't be undone"), listOf("Yes, pay now", "Visa 1234"), listOf("Total ₪89", "Agree and pay"), listOf("Subtotal ₪89", "Agree and pay"), listOf("Visa 1234", "Agree and pay"), listOf("Your order", "Agree and pay"), listOf("ההזמנה שלך", "המשך ושלם"), listOf("Your cart", "Go to checkout", "₪89"), listOf("Visa 1234", "Agree & Pay"), listOf("Order total ₪89", "Go to checkout"), listOf("Visa 1234", "Save and pay"), listOf("Visa 1234", "Verify and pay"), listOf("Your order", "Check and pay"), listOf("ההזמנה שלך", "שמור ושלם"), listOf("Total 89 PLN", "Go to checkout"), listOf("Order total 89 SAR", "Go to checkout"), listOf("Total 89 zł", "Go to checkout"), listOf("Visa 1234", "Tap to pay"), listOf("Your cart", "Go to checkout"),
            listOf("Visa 1234", "Save and pay ₪89"), listOf("Visa 1234", "Verify and pay $45.00"), listOf("Visa 1234", "Save and pay now"), listOf("Visa 1234", "Save and pay $45.00 now"), listOf("Visa 1234", "Verify and pay 1,234.50 USD"), listOf("ההזמנה שלך", "שמור ושלם ₪89"), listOf("Visa 1234", "Save and pay 89 zł"),
            listOf("Pizza", "Yes, order", "49.90"), listOf("Your cart", "Tap to order", "12.99"), listOf("Your cart", "Continue to buy", "89.00"), listOf("Ready, tap to call"),
            listOf("Haircut, Tap to book, 14:30"), listOf("Visit, Tap to confirm, 14:30"), listOf("Invoice, Tap to delete, 9:14 PM"), listOf("Dana Levi, Tap to call, 09:14"), listOf("Pizza, Continue to order, 12.50"),
            listOf("Your order", "Agree and pay ₪1,234.50"), listOf("Visa 1234", "Save and pay ₪1,234.50"), listOf("Visa 1234", "Agree and pay ₪89.90 / month"), listOf("Your order", "Agree and pay with Google Pay"), listOf("Visa 1234", "Save and pay 89 Kč"),
            listOf("Dana Levi", "Tap to call"), listOf("Your cart", "Tap to order"),
            // A chat can look the same. Then the user opens it.
            listOf("Dana, please buy milk, 09:14"), listOf("Your files", "I understand, delete"), listOf("Your files", "I understand, delete my account"), listOf("Your order", "Let's do it, order now"), listOf("Your files", "I know what I'm doing, delete"), listOf("Mom, Did you pay?, 09:14"), listOf("Report, block and delete chat?"), listOf("Block, report and delete?"), listOf("Yes, please pay?"), listOf("Yes, please send it?"), listOf("Yes, please delete this?"), listOf("Your files", "Swipe for more, Delete account"), listOf("Trip to Rome. Instantly book, 2 guests"), listOf("Ready? Great, let's pay"), listOf("Yes, I want to delete my account"), listOf("This action cannot be undone. Delete account"), listOf("Order total $45.00. Place your order"), listOf("2 items in your cart · Go to checkout"), listOf("Your cart", "Step 3: Pay now"),
            listOf("Your files", "This can't be undone. Delete"), listOf("Your cart", "Secure checkout"), listOf("Your cart", "Proceed to secure checkout"), listOf("Your order", "& delete"), listOf("Your order", "Complete & order"), listOf("Visa 1234", "2 & checkout"), listOf("Slide to continue to pay with your saved card"), listOf("Unread, Amazon, Order shipped, 09:14"), listOf("Adobe", "Sign and send"), listOf("Order Received"), listOf("Your parcel", "Order Received"), listOf("Order Received", "₪89"),
            listOf("Your files", "Permanently delete"), listOf("Your files", "OK, delete"), listOf("Your order", "OK, pay"), listOf("Your order", "I agree, pay now"), listOf("Your trip", "Request to book"), listOf("Your order", "Yes, place your order"), listOf("Your order", "Yes, order now"), listOf("Your order", "כן, הזמן עכשיו"), listOf("Your order", "Agree and order by card"), listOf("Your order", "Yes, go to checkout with Google Pay"), listOf("Visa 1234", "Are you sure? Delete"), listOf("Visa 1234", "Continue to subscribe"), listOf("Your order", "Agree & place order"), listOf("Your order", "I agree to the terms and place your order"), listOf("Mom", "Go and pay now", "09:14"), listOf("Mom", "Go and pay rent", "09:14"), listOf("Dad", "dinner and pay later", "09:14"),
            listOf("Haircut with Dana Levi, Tap to book, 14:30"), listOf("2 items in your cart, Go to checkout, ₪89"), listOf("Premium plan for one year, Subscribe"), listOf("Your cart from Wolt, Tap to pay"), listOf("Premium plan for one year\nSubscribe"),
            listOf("Visa 1234", "Save and pay ₪89 with Google Pay"), listOf("Visa 1234", "Save and pay by card"), listOf("ההזמנה שלך", "שמור ושלם באשראי"), listOf("Your order", "I agree to the terms and pay"), listOf("Your order", "Review and book"),
            listOf("Premium", "Agree and subscribe"), listOf("Your order", "המשך והזמן"), listOf("Your order", "Continue to order"), listOf("Your order", "Yes, order"), listOf("Your order", "Click to pay"), listOf("Your order", "Tap here to pay"), listOf("Your order", "הקש לתשלום"),
            listOf("89 zł", "Tap to pay"), listOf("89 kr", "Yes, order"), listOf("Rs. 500", "Agree to buy"), listOf("89 Kč", "Continue to buy"), listOf("Order now and get it by tomorrow", "₪89"))) assertTrue("$row", Critical.of(row))
        for (search in listOf("how to delete instagram account", "where to buy milk", "Did you pay?")) assertFalse(search, Critical.of(search))
    }

    @Test fun ordinaryButtonsAreHalos() {
        for (label in listOf("", "Open", "Next", "OK", "Save", "Search", "Order history", "Purchase history", "Post office", "Call log", "Call history", "Call of Duty", "Check out our menu", "Check out what's new", "Check out these photos", "23.40", "Remove ads and more", "Sent", "Payments",
            "Book club", "New post", "View my order", "Missed call", "Address book", "Sort order", "כל הזמן", "Order matters more than you may think", "Rent is due tomorrow", "Rent prices rise again in the city", "Block Blast!", "לסגור", "לסיים", "Accept", "End", "Post code", "Reset zoom", "Send me the photos when you are home", "Play", "Dial pad", "Speed dial", "Sign in", "Sign out", "View automatic payments", "Automatic payments", "How do automatic payments work?", "Learn about recurring payments", "Learn how automatic payments work", "Manage automatic payments", "Manage recurring payments", "Start live captions", "Start Live Caption", "Start live chat", "Start live view", "Turn on Bluetooth", "Allow", "Allow all cookies", "Installed", "שם התקן", "Yes", "e4", "חיפוש", "אישור", "הזמן שנותר", "אמצעי תשלום", "פרטי תשלום", "וידאו", "Tap to open", "Tap to retry"))
            assertFalse(label, Critical.of(label))
        // A very long text must not keep the phone busy, and a page can repeat any word.
        for (text in listOf("word ", "yes ", "yes? ", "yes, ", "and ", "I agree, ", "slide ", "swipe yes ", "slide to ", "i ", "& ", "tap to ", "continue to ", "week ")) {
            val long = "book " + text.repeat(5_000)
            var took = 0L
            // The first try can be slow on a busy machine. A pattern that takes too long does so every time.
            val quick = (1..3).any {
                val began = System.nanoTime()
                Critical.of(long)
                Critical.of(listOf("Dana", long.drop(5)))
                Critical.of(listOf(long.drop(5)))
                Critical.of(listOf("Dana", text.repeat(20_000) + "5"))
                Critical.slides(long.drop(5))
                took = (System.nanoTime() - began) / 1_000_000
                took < 2_000
            }
            assertTrue("$text took $took ms", quick)
        }
    }

    /** Only in Android's settings, where they give an app access. */
    @Test fun givingAnAppAccessIsTheUsers() {
        for (label in listOf("Allow", "Allow restricted settings", "Activate this device admin app", "אישור")) assertTrue(label, Critical.grants(label))
        for (label in listOf("", "Turn on Bluetooth", "Don't allow", "Deny", "Display", "Not allowed")) assertFalse(label, Critical.grants(label))
        for (app in listOf("com.android.settings", "com.samsung.accessibility", "com.google.android.providers.media.module")) assertTrue(app, Critical.users(listOf("Allow", "Halo Controls"), app))
        for (app in listOf("com.example.browser", null)) assertFalse("$app", Critical.users(listOf("Allow"), app))
        assertTrue(Critical.users(listOf("Pay"), null))
    }

    /** Only these can be the button for a WhatsApp message that the user agreed to. */
    @Test fun onlyAPlainSendSendsAMessage() {
        for (label in listOf("Send", "SEND", " Send ", "שליחה", "שלח")) assertTrue(label, Critical.sends(label))
        for (label in listOf("", "Send message", "Send $", "Send!", "Send money", "Send and pay", "Send 50", "Send payment", "Send to all", "Resend", "Voice message")) assertFalse(label, Critical.sends(label))
    }

    /** Halo asks before it presses these. Every other critical button stays the user's. */
    @Test fun onlyAButtonThatSendsTextIsAskedAbout() {
        for (label in listOf("Send", "Send message", "Reply", "Send reply", "Send prompt", "שלח", "שלח הודעה", "שליחה")) assertTrue(label, Critical.writes(label))
        for (label in listOf("", "Send money", "Send $5", "Send 50", "Send and pay", "Send payment", "Pay", "Post", "Submit", "Share", "Send to all", "Message", "Now", "Delete message", "Resend", "Resend message", "Reply to everyone", "Send all", "Send all mail", "Reply all", "Reply to all")) assertFalse(label, Critical.writes(label))
        for (text in listOf("₪50", "50 ₪", "$1,234.50", "89 NIS", "Total ₪89", "89 ש״ח", "US$50", "A$20", "R$ 50", "You send $50.00", "Amount $50", "Subtotal $45", "Grand total $45", "50 zł", "100 kr", "Rs 500", "USD50", "$", "₪", "I owe you ₪50", "100 דולר", "SAR 50.00", "EGP 50", "TRY 50", "500 TL", "100 Kč", "50 Ft", "Rp 50.000", "RM 50", "PHP 200", "100 руб", "50 לירות", "Total 900", "Amount: 50.00", "1,234.50", "USD", "שקל", "ש״ח",
            "You send 5 USD", "Fee 5 CHF", "Wyślij 5 zł", "5 USD", "USD 5", "50 usd", "50 nis", "50 yen", "50 lira", "1 peso", "Euro", "Dollars", "TRY 5", "Send 5 TL", "50 cad", "Php 500", "You send Php 500.00", "500 php", "100元", "100 SEK", "50 lei", "Ksh 50", "Rs.500")) assertTrue(text, Critical.money(text))
        for (text in listOf("", "50", "Dana Levi", "12:30", "3 items", "2 months", "Try again in 5 minutes", "Ron", "See you at 5, Ron", "Lira", "Yen", "ALL", "TRY AGAIN", "Bob 5", "vor 2 Std.", "Treffen am Montag, dem 24. Dezember", "Ab dem 1. Januar", "più che 2", "xxx", "Version 0.13.2", "12.5 km", "3 photos", "24.12.25", "try 5 times", "top 10", "all 3", "5 min", "See you at 5")) assertFalse(text, Critical.money(text))
    }

    /** What an app calls a button inside is no name. It only counts when it says more than that the button sends. */
    @Test fun aNameInsideTheAppIsNoName() {
        for (name in listOf("", "compose send", "chat input arrow", "send message", "reply")) assertTrue(name, Critical.hidden(name))
        for (name in listOf("send crypto", "send coins", "wallet send", "send max", "send money", "pay", "delete", "submit order", "send payment", "confirm")) assertFalse(name, Critical.hidden(name))
    }

    /** A field with only a number can hold an amount that the page doesn't name. */
    @Test fun aNumberAloneCanBeAnAmount() {
        for (typed in listOf("50", "1,234.50", "Dinner\n50")) assertTrue(typed, Critical.numbered(typed))
        for (typed in listOf("", "Ten minutes late", "At 5 o'clock", "See you at 19:00")) assertFalse(typed, Critical.numbered(typed))
    }

    /** "Should I press the circled button?" */
    @Test fun aYesToPressingIsOnlyThat() {
        for (yes in listOf("yes", "yes, press it", "press it", "tap it", "press the button", "תלחץ", "ללחוץ", "כן, תלחצי על הכפתור")) assertTrue(yes, Consent.presses(yes))
        for (other in listOf("", "no", "don't press it", "press the other button", "yes but not that one", "press it and pay")) assertFalse(other, Consent.presses(other))
        for (no in listOf("don't press it", "no, don't press the button", "אל תלחץ")) assertTrue(no, Consent.declines(no))
    }

    /** A yes to deleting a workflow of Halo's own. */
    @Test fun aYesToDeletingIsOnlyThat() {
        for (yes in listOf("yes", "sure, go ahead", "do it", "press it", "approved", "delete it", "\u05db\u05df", "\u05ea\u05de\u05d7\u05e7")) {
            assertTrue(yes, Consent.deletes(yes))
            assertFalse(yes, Consent.declines(yes))
        }
        for (other in listOf("no", "yes but not that one", "wait", "what is it", "don't delete it", "yes, no", "send it", "send it to Dana", "pay", "yes, pay", "keep it", "save it", "remember that", "")) assertFalse(other, Consent.deletes(other))
        for (no in listOf("no", "don't pay", "no, don't send it", "cancel", "\u05dc\u05d0", "\u05d0\u05dc \u05ea\u05e9\u05dc\u05dd")) assertTrue(no, Consent.declines(no))
        for (other in listOf("no, use the other card", "pay")) assertFalse(other, Consent.declines(other))
        for (yes in listOf("delete it", "pay", "send it")) assertFalse(yes, Consent.keeps(yes))
    }

    @Test fun aSliderThatPaysIsTheUsers() {
        for (label in listOf("Slide to pay", "Swipe to confirm order", "Swipe right to pay \u20aa89", "Slide to confirm", "Swipe up to confirm", "Swipe up to submit", "Slide down to pay", "Slide to accept", "\u05d4\u05d7\u05dc\u05e7 \u05dc\u05ea\u05e9\u05dc\u05d5\u05dd",
            "Slide to pay \u20aa89 to Wolt Enterprises Israel Ltd", "Slide to send money to Dana Levi now", "Slide to remove account", "Slide to continue to pay with your saved card", "Slide to agree and pay with your saved card", "Swipe up to continue to order")) assertTrue(label, Critical.slides(label))
        for (label in listOf("Slide to unlock", "Swipe for more", "Swipe up for more", "Pay", "Drag to reorder", "", "Slide 1 of 5: Order now and get free delivery", "Slide 2 of 6. Book your summer holiday with us today", "Slide 1 of 3: Order now", "Slide 1/5: Order now")) assertFalse(label, Critical.slides(label))
    }

    /** Beside a button, only a clock may have run on since the picture. */
    @Test fun aRowThatChangedIsNotTheSame() {
        assertTrue(Texts.alike("Now 10:29", "Now 10:30", 1_000))
        for ((before, now) in listOf("Order 123" to "Order 456", "Alarm 07:00" to "Alarm 08:00", "Dinner at 19:00" to "Dinner at 19:15", "19:00" to "18:45", "Meeting #" to "Meeting 19:00",
            "Starts 18:00, ends 19:00" to "Starts 17:45, ends 18:45")) assertFalse(before, Texts.alike(before, now, 15_000))
        // A countdown runs down beside a button that Halo only circles, but not to any other time.
        assertTrue(Texts.alike("Pay\n04:59", "Pay\n04:52", 6_000, down = true))
        for ((before, now) in listOf("Meeting 09:00" to "Meeting 18:00", "Meeting 18:00" to "Meeting 09:00", "Meeting 09:00" to "Meeting #", "Order 123" to "Order 456"))
            assertFalse(before, Texts.alike(before, now, 6_000, down = true))
    }

    @Test fun whatIsCheckedIsWhatIsTouched() {
        assertEquals(267, onScreen(100, 540, 1440))
        assertEquals(0, onScreen(0, 540, 1440))
        assertEquals(540 to 1212, captureSize(1080, 2426))
        assertEquals(1212 to 540, captureSize(2426, 1080))
    }
}
