//! Text formatting for mobile background notifications: delegates to `meshcore_domain::format`.

pub use meshcore_domain::format::plain_text;

#[cfg(test)]
mod tests {
    use super::plain_text;

    #[test]
    fn markers_go_and_hidden_text_is_covered() {
        assert_eq!(
            plain_text("Кто слышит репитер на **Лысой горе**?"),
            "Кто слышит репитер на Лысой горе?"
        );
        assert_eq!(plain_text("Пароль: ||сосна42||"), "Пароль: ▒▒▒");
        assert_eq!(plain_text("Так:\n```\nset tx 22\n```"), "Так:\nset tx 22");
        assert_eq!(
            plain_text("**жирный __и курсив__**, ~~Еду~~"),
            "жирный и курсив, Еду"
        );
        assert_eq!(plain_text("`**как есть**`"), "**как есть**");
    }

    #[test]
    fn a_formula_reads_as_its_tex_and_prices_stay() {
        assert_eq!(
            plain_text("Энергия $$ E=mc^2 $$, ясно"),
            "Энергия E=mc^2, ясно"
        );
        assert_eq!(plain_text(r"$$\frac{a}{**b**}$$"), r"\frac{a}{**b**}");
        assert_eq!(plain_text("**$$x$$**"), "x");
        for text in ["$5 и $10", "Кафе $$$, бар $$", "$$ $$", "$$$x$$$"] {
            assert_eq!(plain_text(text), text);
        }
    }

    #[test]
    fn single_markers_spaces_inside_and_lone_markers_stay() {
        for text in [
            "2*3*4",
            "*привет* всем _так_",
            "node_v2_final.txt ^_^",
            "** жирный **",
            "**без пары",
            "****",
            "`a\nb`",
            "```\n\n```",
        ] {
            assert_eq!(plain_text(text), text);
        }
    }

    #[test]
    fn addresses_places_and_mentions_keep_their_markers() {
        assert_eq!(
            plain_text("https://site.ru/a__b__c"),
            "https://site.ru/a__b__c"
        );
        assert_eq!(plain_text("@[Node__1__] привет"), "@[Node__1__] привет");
        assert_eq!(
            plain_text("m:55.75,37.61||WAY и ||тайна||"),
            "m:55.75,37.61||WAY и ▒▒▒"
        );
        assert_eq!(
            plain_text("и **https://meshcore.io**, пароль"),
            "и https://meshcore.io, пароль"
        );
        assert_eq!(
            plain_text("(**https://meshcore.io**)."),
            "(https://meshcore.io)."
        );
        assert_eq!(plain_text("`https://meshcore.io`"), "https://meshcore.io");
    }
}
