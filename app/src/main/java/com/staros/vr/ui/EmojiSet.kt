package com.staros.vr.ui

/**
 * The keyboard's emoji, by category, plus the ones you used last (kept on the phone only).
 * The keyboard shows only those the phone's own font can draw, so older phones see no boxes.
 */
object EmojiSet {
    enum class Cat(val icon: String) {
        RECENT("🕘"), SMILEYS("😀"), HANDS("👋"), HEARTS("❤️"), ANIMALS("🐱"), FOOD("🍔"),
        ACTIVITY("⚽"), TRAVEL("✈️"), OBJECTS("💡"), FLAGS("🏁"),
    }

    private val data = mapOf(
        Cat.SMILEYS to "😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😙 😚 😋 😛 😝 😜 🤪 🤨 🧐 🤓 😎 🤩 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 🥺 😢 😭 😤 😠 😡 🤯 😳 🥵 🥶 😱 😨 😰 😥 😓 🤗 🤔 🤭 🤫 🤥 😶 😐 😑 😬 🙄 😯 😦 😧 😮 😲 🥱 😴 🤤 😪 😵 🤐 🥴 🤢 🤮 🤧 😷 🤒 🤕 🤑 🤠 😈 👻 💀 🤖 👽 💩 🙈 🙉 🙊",
        Cat.HANDS to "👋 🤚 🖐️ ✋ 🖖 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ 👍 👎 ✊ 👊 🤛 🤜 👏 🙌 👐 🤲 🤝 🙏 ✍️ 💪 🦾 👀 👁️ 🧠 👶 🧒 👦 👧 🧑 👨 👩 🧔 👴 👵 🙋 🙆 🙅 🤷 🤦 🙇 💁 🧕 👳 👮 👷 🧑‍💻 🧑‍🍳 🧑‍🎓 🏃 🚶 🧍 💃 🕺",
        Cat.HEARTS to "❤️ 🧡 💛 💚 💙 💜 🤎 🖤 🤍 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💟 ♥️ 💋 💯 💢 💥 💫 💦 💨 🕊️ 🌹 🥀 💐 🌸 ✨ ⭐ 🌟 🔥 🎉 🎊",
        Cat.ANIMALS to "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🐦 🐤 🦆 🦅 🦉 🐺 🐴 🦄 🐝 🦋 🐌 🐞 🐢 🐍 🦎 🐙 🦑 🦀 🐬 🐳 🦈 🐊 🐅 🦓 🐘 🐪 🐫 🦒 🐎 🐑 🐐 🦌 🐕 🐈 🐓 🦚 🦜 🌵 🌴 🌳 🌲 🌿 🍀 🍁 🍂 🌾 🌷 🌻 🌼 🌞 🌝 🌙 ⭐ ⛅ 🌧️ ⛈️ ❄️ ☃️ 🌈 🌊",
        Cat.FOOD to "🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🫐 🍈 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🥑 🥦 🥒 🌶️ 🌽 🥕 🥔 🍠 🥐 🍞 🥖 🧀 🥚 🍳 🥞 🧇 🥓 🍗 🍖 🌭 🍔 🍟 🍕 🥪 🌮 🌯 🥗 🍝 🍜 🍲 🍛 🍣 🍱 🥟 🍤 🍚 🍙 🍦 🍰 🎂 🧁 🍫 🍬 🍭 🍩 🍪 🥜 ☕ 🍵 🧃 🥤 🧋 🧊 🥛 🫖",
        Cat.ACTIVITY to "⚽ 🏀 🏈 ⚾ 🎾 🏐 🏉 🎱 🏓 🏸 🥅 🏒 🏏 ⛳ 🏹 🎣 🥊 🥋 ⛸️ 🎿 🏂 🏋️ 🤸 🏊 🚴 🏆 🥇 🥈 🥉 🏅 🎖️ 🎮 🕹️ 🎲 ♟️ 🧩 🎯 🎳 🎰 🎨 🎬 🎤 🎧 🎼 🎹 🥁 🎷 🎺 🎸 🎻 🎟️ 🎪",
        Cat.TRAVEL to "🚗 🚕 🚙 🚌 🏎️ 🚓 🚑 🚒 🛻 🚚 🏍️ 🛵 🚲 🛴 🚨 🚆 🚇 🚊 ✈️ 🛫 🛬 🚁 🚀 🛸 🚢 ⛵ 🚤 ⚓ ⛽ 🗺️ 🧭 🏔️ ⛰️ 🏕️ 🏖️ 🏜️ 🏝️ 🏟️ 🏛️ 🏠 🏡 🏢 🏬 🏥 🏦 🏨 🏪 🏫 🕌 🕋 🌃 🌆 🌇 🌉 🎡 🎢 🌅 🌄",
        Cat.OBJECTS to "⌚ 📱 💻 ⌨️ 🖥️ 🖨️ 🖱️ 💾 💿 📷 📸 📹 🎥 📺 📻 🎙️ ⏰ ⌛ ⏳ 📡 🔋 🔌 💡 🔦 🕯️ 💸 💵 💰 💳 💎 🔧 🔨 🛠️ 🔑 🗝️ 🚪 🛋️ 🛏️ 🧸 🎁 🎈 📦 ✉️ 📩 📝 📚 📖 🔖 📌 📎 ✂️ 🔒 🔓 🔔 🎀 🕶️ 👓 👕 👖 👗 👟 👑 🧢 🎒 ☂️",
        Cat.FLAGS to "🇸🇦 🇦🇪 🇰🇼 🇶🇦 🇧🇭 🇴🇲 🇾🇪 🇪🇬 🇯🇴 🇮🇶 🇸🇾 🇱🇧 🇵🇸 🇸🇩 🇱🇾 🇹🇳 🇩🇿 🇲🇦 🇹🇷 🇺🇸 🇬🇧 🇫🇷 🇩🇪 🇮🇹 🇪🇸 🇯🇵 🇰🇷 🇨🇳 🇮🇳 🇵🇰 🇧🇷 🇦🇷 🏁 🚩 🏳️ 🏴",
    ).mapValues { (_, v) -> v.split(' ').filter { it.isNotBlank() }.distinct() }

    fun of(c: Cat): List<String> = data[c] ?: emptyList()

    /** The list of recent emoji after using [e]: it goes first, once, and only the last [max] stay. */
    fun used(recent: List<String>, e: String, max: Int = 30): List<String> = (listOf(e) + recent.filter { it != e }).take(max)

    fun encode(list: List<String>) = list.joinToString(" ")
    fun decode(s: String): List<String> = s.split(' ').filter { it.isNotBlank() }

    fun pages(count: Int, per: Int): Int = maxOf(1, (count + per - 1) / per)
    fun page(list: List<String>, index: Int, per: Int): List<String> = list.drop(index * per).take(per)
}
