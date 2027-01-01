package vn.astrax.anti;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** Mã màu kiểu &a &l trong config. */
final class Text {
    private Text() {}
    static Component of(String s) { return LegacyComponentSerializer.legacyAmpersand().deserialize(s); }
    static String plain(String s) { return s.replaceAll("(?i)&[0-9a-fk-or]", ""); }
}
