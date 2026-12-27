<div dir="rtl">

# Transit

אפליקציית אנדרואיד לתחבורה הציבורית בישראל. בלי הרשמה, פרסומות או מעקב.

**מה יש בגרסה 0.1:** תחנות קרובות, חיפוש תחנות, קווים וכתובות, מפת תחנות, ומסלול של כל קו. **עדיין אין** זמני הגעה, תכנון מסלול, התראות ומועדפים. הם בפיתוח.

## התקנה

דרוש אנדרואיד 8 ומעלה.

1. להוריד את קובץ ה-APK מ-[Releases](../../releases) בטלפון ולפתוח אותו.
2. אם הטלפון מבקש, לאשר לדפדפן "התקנת אפליקציות לא מוכרות".
3. ללחוץ **התקנה**. ייתכן שתופיע אזהרה של Play Protect, כי האפליקציה לא מגיעה מחנות Google.

עדכון מתקינים באותה דרך, מעל הגרסה הקיימת.

## מקורות

- תחנות, קווים ולוחות זמנים: [משרד התחבורה](https://www.gov.il/he/pages/gtfs_general_transit_feed_specifications)
- כתובות: [Transitous](https://transitous.org/sources/)
- מפה: [OpenFreeMap](https://openfreemap.org/), © [OpenMapTiles](https://openmaptiles.org/), © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright)

האפליקציה אינה קשורה למשרד התחבורה או למפעילים.

## מגבלות

- תוואי מדויק של רכבות לא קיים בנתונים, ולכן מוצגות רק התחנות.
- בלי אינטרנט אין רקע למפה ואין חיפוש כתובות. חיפוש תחנות וקווים עובד.

## פיתוח

[CLAUDE.md](CLAUDE.md) · [לוח הזמנים](docs/database.md) · [חתימה](docs/signing.md) · [דוח בדיקות](docs/test-report.md)

הקוד ברישיון [Apache 2.0](LICENSE). הגופנים Rubik ו-Noto Sans ברישיון OFL ([Rubik](licenses/Rubik-OFL.txt), [Noto Sans](licenses/NotoSans-OFL.txt)).

</div>
