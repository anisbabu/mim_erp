// Shared BOARD/HARDWARE product field data and SKU/full-name generators.
// Used by the full product editor (app/master/products) and the quick-add
// drawer opened from other screens (e.g. a new purchase order) so both stay
// in sync on categories, thicknesses, colors and the required-field rules.
import type { Product } from "@/lib/api";
import { banglaName, followBanglaName } from "@/lib/banglaName";

export const CATEGORIES = ["MDF", "PLY", "MELAMINE", "HPL", "ACRYLIC SHEET", "MARINE ACRYLIC", "FORMICA", "PVC", "EDGING", "PLAIN BOARD", "LOOSE VENEER", "VENEER", "ELEGANT", "WPC"];
const THICKNESSES = [6, 12, 16.3, 18, 19, 25];
const PLY_THICKNESSES = [2, 3, 4, 6, 8, 10, 12, 15, 16, 16.3, 18, 19, 25, 36];
const PVC_THICKNESSES = [1.75, 2.75, 3.75, 4.75, 7.5, 12, 18, 25];
const MDF_THICKNESSES = [3, 6, 9, 12, 18, 25];
const MELAMINE_THICKNESSES = [3, 6, 9, 12, 16, 18, 25];
const VENEER_BOARD_THICKNESSES = [12, 18];
const FORMICA_THICKNESSES = [0.4, 0.5, 0.7];
const CATEGORY_THICKNESSES: Record<string, number[]> = {
  "PLY": PLY_THICKNESSES,
  "PVC": PVC_THICKNESSES,
  "MDF": MDF_THICKNESSES,
  "MELAMINE": MELAMINE_THICKNESSES,
  "VENEER": VENEER_BOARD_THICKNESSES,
  "FORMICA": FORMICA_THICKNESSES,
  "ACRYLIC SHEET": [0.8, ...THICKNESSES],
};
/** Thickness typed by hand: above 0, up to 100, at most 2 decimals; undefined when it is not. */
export function parseThickness(typed: string): number | undefined {
  const s = typed.trim().replace(/ *(MM|INCH)$/i, "");
  const v = Number(s);
  return /^(\d+(\.\d{1,2})?|\.\d{1,2})$/.test(s) && v > 0 && v <= 100 ? v : undefined;
}
/** Edging size typed by hand, written as in the list: "0.5 x 19" is ".5X19"; undefined when it is not a size. */
export function parseEdgingSize(typed: string): string | undefined {
  const s = typed.toUpperCase().replace(/\s+/g, "").replace("*", "X").replace(/^0+(?=\.)/, "");
  return /^(\d+(\.\d+)?|\.\d+)X\d+(\.\d+)?$/.test(s) ? s : undefined;
}
type Sized = { type?: string; category?: string; thicknessMm?: number; thicknessLabel?: string; edgingSize?: string };
/** The usual thicknesses of a category, those its products already have, and the one on the form now. */
export function thicknessesFor(category: string | undefined, products: Sized[], current?: number): number[] {
  const out = new Set(category === "LOOSE VENEER" ? VENEER_THICKNESSES : (category && CATEGORY_THICKNESSES[category]) || THICKNESSES);
  for (const p of products) {
    if (!category || p.category !== category || p.thicknessMm == null || p.thicknessLabel) continue;
    const v = parseThickness(String(Number(p.thicknessMm)));   // leaves out slips of the old data such as 1145
    if (v != null) out.add(v);
  }
  if (current != null) out.add(Number(current));
  return Array.from(out).sort((a, b) => a - b);
}
/** The same for edging. A saved size is kept as it is written, even when the list would write it another way. */
export function edgingSizesFor(products: Sized[], current?: string): string[] {
  const out = new Set(EDGING_SIZES);
  for (const p of products) {
    const v = p.category === "EDGING" && p.edgingSize ? parseEdgingSize(p.edgingSize) : undefined;
    if (v) out.add(v);
  }
  if (current) out.add(current);
  const n = (x: string) => x.split("X").map(Number);
  return Array.from(out).sort((a, b) => n(a)[0] - n(b)[0] || (n(a)[1] ?? 0) - (n(b)[1] ?? 0));
}
const EDGING_SIZES = [
  ".5X19", ".5X22", ".5X29", ".5X38",
  "1X19", "1X22", "1X29", "1X38",
  "2X19", "2X22", "2X29", "2X38",
];
const VENEER_THICKNESSES = [2.5, 4, 6];
const MELAMINE_COLORS = [
  "ALBINO OAK", "ALVINO OAK", "AMBER OAK", "AMBER SILK", "AMBER SPECIAL TEAK",
  "AMBER TEAK", "AMERICAN TEAK", "AMERICAN WALNUT", "ANATUR", "ANATURE", "ANTIC",
  "ANTIC EMBER GLOSSY", "ANTIC EMBER MAT", "ARCTIC IVORY GLOSSY", "ARCTIC IVORY LBA",
  "ARCTIC IVORY MAT", "ARIT", "ARKANSAS", "ARTIFACT", "AURORA GLOW GLOSSY",
  "AURORA GLOW MAT", "BASALT ROCK GLOSSY", "BEECH", "BLACK", "BLACK AMBUSH",
  "BLACK OAK", "BLACK OAK 734", "BLACK WENGE", "BLACK WOOD", "BLUE", "BRAWON CARPET",
  "BURMA TEAK", "CANADIAN TEAK", "CARAMEL", "CARTOON-2", "CATANIA OAK", "CEDER",
  "CHEERY", "CHERRY", "CHESSNUT", "CHINA WALNUT", "CHINESE TEAK", "CHOCOLATIC",
  "CHOCOLETIC", "CLASSIC WOOD GLOSSY", "CLASSIC WOOD MAT", "CLOUDY CAMRIC",
  "COAST LINE", "COST LINE", "CRAFT CANVAS", "CROWN OAK", "CRYSTAL MARBLE",
  "CTG TAEK", "CTG TEAK", "DALIYA", "DARK OAK", "DARK WALNUT", "DEEP CHEERY",
  "DEEP CHERRY", "DEEP WALNUT", "EBONY", "ECLIPSE MATTE GLOSSY", "ECLIPSE MATTE MAT",
  "ELEGANCE OAK", "FEBRIC", "FOZIL OAK", "FROZEN STONE", "GARNET GRAIN GLOSSY",
  "GARNET GRAIN MAT", "GOLD WOOD", "GOLDEN FLOWER", "GOLDEN FLOWRRY",
  "GOLDEN FOLLWARY", "GOLDEN OAK", "GOLDEN TEAK", "GOLDEN WOOD", "GRAPHITE",
  "GRAPHITE MAT", "GREEN", "GREY", "GREY GLOSSY", "GREY MARBLE", "GREY MAT",
  "HAVANA OAK", "IMPERIAL TEAK GLOSSY", "JAPANESE SILK", "JAPANIC SLIK",
  "JET BLACK GLOSSY", "KANADIAN PAINE", "KHAN TEAK", "LIGHT CHERRY", "LIGHT WOOD",
  "LUNAR FROST GLOSSY", "LUNAR FROST LBA", "MAPEL", "MAPLE", "MARBLE",
  "MAXCICAN OAK", "MAXICAN OAK", "MEHAGONI", "MEHOGONI", "MEHOGONY", "MEHOGUNI",
  "METALIC", "METALLIC", "MIDNIGHT BLACK GLOSSY", "MIDNIGHT BLACK LBA",
  "MIDNIGHT BLACK MAT", "MILKWAY MAT", "MILKYWAY GLOSSY", "MILKYWAY MAT",
  "MIOST TEAK", "MOIST TEAK", "MONUMENT OAK", "NEBULA MIST GLOSSY",
  "NEBULA MIST MAT", "NEW TEAK", "NIJARIAN TEAK", "NIZERIAN TEAK",
  "NORDIC BIRCH GLOSSY", "OAK", "OAK PATCH", "ORANGE", "ORANGE CIRCLE", "P.GREEN",
  "PAPAI", "PAROT GREEN", "PARROT GREEN", "PEARL MARBLE GREY", "PEARL WHITE",
  "PEOGOUT MARBLE-4", "PEUEOT MARBLE-4", "PINK WAVE", "PINK/GOLAPI", "PLY BLACK",
  "PREMIUM TEAK", "PROME TAEK", "PROME TEAK", "PROME TEAK 3D", "PROVATI -36",
  "PURPLE", "PURPLE PEARL", "QUEEN FOLLOWRY", "QUEEN FOLLWORY", "RED",
  "RED ARTIFACT", "RED MARBLE", "RED OAK", "RED OAK CROWN", "REGULAR WHITE GLOSSY",
  "REGULAR WHITE MAT", "ROCKY OAK", "ROSE WOOD", "ROYAL CROWN", "SANI TEAK",
  "SANTANA OAK", "SHADI TEAK", "SHADY TEAK", "SHAN TAEK", "SHAN TEAK", "SHANI WOOD",
  "SHINE WOOD", "SHOYKAT", "SILK", "SILK LINE", "SILKY BLACK", "SILKY BROWN",
  "SILVER GREY", "SILVER LINE", "SILVER OAK", "SMOKE", "SOIKAT", "SOLAR FLARE GLOSSY",
  "SOLAR FLARE MAT", "SOLIA OAK CLAY", "SONALI", "SONOMA OAK", "SONOMA OAK MAT",
  "SPACE BLACK GLOSSY", "SPACE BLACK MAT", "SPACE GREY GLOSSY", "SPACE GREY LBA",
  "SPACE GREY MAT", "SPAIDER", "SPANISH OAK", "SPECIAL TEAK", "STARLIGHT GLOSSY",
  "STARLIGHT MAT", "SUBORNO", "SUN T/BROWN CARPET", "SUPER", "SUPER OAK",
  "SWICH SILK", "TEAK SPECIAL", "TECTONIC CLAY LBA", "WALNUT", "WENGE", "WHITE",
  "WHITE 22", "WHITE BEECH", "WHITE CAMBRICK", "WHITE CASTLE", "WHITE CEDAR",
  "WHITE CEDER", "WHITE GLOSSY", "WHITE MARBLE", "WHITE MAT", "WHITE OAK",
  "WHITE TEAK", "WHITE WALNUT", "WILLOW", "WOOD BLACK", "WOOD GRAIN WHITE",
  "WOODEN RING", "YELLOW", "ZEBRA LINE", "ZEN TEAK",
];
const PLY_COLORS = [
  "ACRYLIC", "AMBLE TEAK", "AMERICAN CHERRY", "ARTIFICIAL", "ARTIFICIYAL", "ASH",
  "BEECH", "BLACK CHAPELI", "BROWN", "BROWN GORJAN", "BT CROWN ELITE",
  "BT SHADY GRAIN", "BURL", "BURMA TEAK", "BURMA TEAK APPLE", "BURMA TEAK FLOWERY",
  "BURMA TEAK LIME", "BURMA TEAK LINE", "BURMATEAK", "CALIFONIA EBONY", "CEDAR",
  "CHAMPA", "CHAPELI", "CHAPILI", "CHESTNUT", "COCO BROWN", "COMMERCIAL",
  "CROWN OAK", "CROWN TEAK", "CROWNTEAK", "CURLY TEAK", "EBONI", "EBONY",
  "ENGINEERING", "FISH ASH", "FORMICA", "GARJON", "GOLD", "GOLDEN ORNATE TEAK",
  "GOLDEN TEAK", "GP", "MARINE", "MARINE BURMA TEAK", "MARINE CT", "MARINE GARJON",
  "MARINE RED OAK", "MARINE US WALNUT", "MEHOGONY CROWN", "NUT", "OAK", "PINE",
  "RADIENT", "RED OAK", "RETARDANT", "RICON", "RO", "ROYAL", "ROYALE",
  "ROYEL CROWN TEAK", "RUSTIC", "SAPELLI", "SHATARING", "SHUTERING", "SHUTTERING",
  "ST", "SUPER ALIEN", "SUPER SAPELLI", "SUPER STRAIGHT TEAK", "SUPER TEAK",
  "SUPER WHITE ASH", "SWISS WALNUT", "TEAK", "URBAN TEAK", "USA BLACK WALNUT",
  "WALLNUT", "WENGE", "WHITE OAK",
];
const MDF_COLORS = [
  "ALBINIO", "ALVINO OAK", "ANATUR", "ANTIC", "BEECH", "BEECH VENEER", "BLACK",
  "BLUE", "BURMA TEAK", "CHAMP", "CHOCOLATIC", "CROWN OAK", "CTG TEAK",
  "DEEP CHERRY", "GRAPHITE", "GREY", "HAVANA OAK", "LIGHT CHERRY", "MAPLE",
  "MEHOGONY", "OAK", "ORANGE", "PARROT GREEN", "PROME TEAK", "RED", "RED OAK",
  "REGEL OAK", "SHAN TEAK", "SUPER OAK", "WALNUT", "WHITE", "YELLOW",
];
const PVC_COLORS = [
  "ANTIC", "BEECH", "BLACK", "BLUE", "BROWN", "BURMA TEAK", "CHASTNUT", "CHERRY",
  "COFFEE", "CROWN", "ECO", "GOLD", "GOLDEN TEAK", "GREEN", "GREY", "HAVANA OAK",
  "LUMBER", "MAHOGANY", "MAPLE", "MEHOGONY", "NATURAL", "ORANGE", "PINK",
  "PREMIUM", "PROME TEAK", "RED", "ROYAL", "SHAN TEAK", "TOUCH WOOD", "WALNUT",
  "WHITE", "WOOD", "WOODEN",
];
const FORMICA_COLORS = [
  "ALVINO OAK", "BEECH", "BLACK", "BURMA TEAK", "GRAPHITE", "GREY", "HAVANA OAK",
  "MILK WHITE", "PROME TEAK", "RED", "SHAN TEAK", "WHITE", "WHITE SUEDE",
];
const CATEGORY_COLORS: Record<string, string[]> = {
  "MELAMINE": MELAMINE_COLORS,
  "PLY": PLY_COLORS,
  "MDF": MDF_COLORS,
  "PVC": PVC_COLORS,
  "FORMICA": FORMICA_COLORS,
};
export const COLORS = [
  "ASH", "Amble teak", "American Cherry", "BT", "BT Apple", "BT Crown Elite",
  "BT Shady grain", "BT- Lime", "Beech", "Black Chapeli", "Brown Gorjan",
  "Burma Teak Flowery", "CROWN OAK", "CT", "Califonia Ebony", "Cedar", "Champa",
  "Chestnut", "Coco Brown", "Commercial", "Curly Teak", "Fish Ash", "Garjon",
  "Golden Ornate Teak", "Golden Teak", "Marine BT", "Marine CT", "Marine Red Oak",
  "Marine US Walnut", "Marine garjon", "Mehogony Crown", "Pine", "RUSTIC", "Radient",
  "Red Oak", "Royel Crown Teak", "Shuttering", "Super Alien", "Super Sapelli",
  "Super Straight Teak", "Super White Ash", "SuperTeak", "Swiss Walnut",
  "USA Black Walnut", "Urban Teak", "Wenge", "White oak",
];
export function colorOptionsFor(category?: string): string[] {
  return (category && CATEGORY_COLORS[category]) || COLORS;
}
export const SIDES = [
  { value: "O/S", label: "ONE SIDE" },
  { value: "B/S", label: "BOTH SIDE" },
];
export const HW_UNITS = ["PCS", "SET", "KG", "MTR", "BOX", "ROLL", "PAIR", "DOZ", "INCH", "FEET"];
const CAT_CODE: Record<string, string> = {
  "MDF": "M", "PLY": "P", "MELAMINE": "ML", "HPL": "H",
  "ACRYLIC SHEET": "A", "MARINE ACRYLIC": "MA", "FORMICA": "F", "PVC": "PV",
};

export function unitForCategory(category?: string) {
  if (category === "EDGING") return "FEET";
  if (category === "LOOSE VENEER") return "FEET";
  return "PCS";
}

const sizePart = (f: { thicknessMm?: number; edgingSize?: string; category?: string }) =>
  f.category === "EDGING" ? (f.edgingSize ?? "") : (f.thicknessMm != null ? `${f.thicknessMm}MM` : "");
/** A name that is already a full one: "18MM RED OAK PLY (AHMED)". */
function startsWithSize(f: { thicknessMm?: number; edgingSize?: string; name?: string; category?: string }): boolean {
  const name = f.name?.trim().toUpperCase() ?? "", size = sizePart(f).toUpperCase();
  return /^[\d./]+ *MM\b/.test(name) || (!!size && name.startsWith(size));
}

/** Initials of the fields, then BS for both side, so it differs from the one side board: "18PPRA-BS". */
export function genBoardSku(
  f: { thicknessMm?: number; edgingSize?: string; name?: string; category?: string; color?: string; colorCode?: string; side?: string; supplierId?: string },
  suppliers: { id: string; name: string }[],
): string {
  const th  = f.category === "EDGING"
    ? (f.edgingSize ?? "")
    : (f.thicknessMm ? String(Math.round(f.thicknessMm)) : "");
  // a full name starts with the size ("18MM RED OAK PLY"): the category gives the letter then
  const n   = (startsWithSize(f) ? f.category : f.name)?.trim()[0]?.toUpperCase() ?? "";
  const c   = CAT_CODE[f.category ?? ""] ?? "";
  const col = f.color?.trim()[0]?.toUpperCase() ?? "";
  const sup = suppliers.find((s) => s.id === f.supplierId)?.name?.trim()[0]?.toUpperCase() ?? "";
  const code = `${th}${n}${c}${col}${f.colorCode?.trim() ?? ""}${sup}`;
  return code && f.side === "B/S" ? `${code}-BS` : code;
}

export function genHardwareSku(
  f: { name?: string; supplierId?: string },
  suppliers: { id: string; name: string }[],
): string {
  const n   = f.name?.trim().slice(0, 2).toUpperCase() ?? "";
  const sup = suppliers.find((s) => s.id === f.supplierId)?.name?.trim().slice(0, 2).toUpperCase() ?? "";
  return `${n}${sup}`;
}

const SIDE_IN_NAME = /\b[OB]\/S\b/i;
/** Categories whose full name has the color before the category: "18MM MARINE GARJON PLY", not "18MM MARINE PLY GARJON". */
const COLOR_BEFORE_CATEGORY = ["PLY", "MELAMINE", "VENEER"];

/** Full name with the brand in brackets at the end, e.g. "18MM GARJON PLY (AHMED)"; no brand = no brackets.
 *  Damaged goods get DAMAGE after the thickness: "18MM DAMAGE GARJON PLY (AHMED)".
 *  Both side is written just before the brand: "18MM RED OAK PLY B/S (AHMED)"; one side is not written.
 *  The category ACRYLIC SHEET is written as ACRYLIC: "18MM ACRYLIC 2001 B/S (SUPER)". */
export function genFullName(
  f: { type?: string; thicknessMm?: number; edgingSize?: string; name?: string; category?: string; color?: string; colorCode?: string; side?: string; supplierTag?: string; damage?: boolean },
): string {
  const name = f.name?.trim() ?? "";
  const brand = f.supplierTag?.trim();
  // the typed name may already carry the brand: don't write it twice
  const brandPart = name && brand && !name.toUpperCase().includes(`(${brand.toUpperCase()})`) ? `(${brand})` : "";
  // the typed name may already say DAMAGE too
  const damagePart = f.damage && !isDamageName(name) ? "DAMAGE" : "";
  if (f.type !== "BOARD") return [name && damagePart, name, brandPart].filter(Boolean).join(" ");
  const thicknessPart = sizePart(f);
  if (startsWithSize(f)) {
    // already a full name: follow the size, and add only what it does not say yet
    let full = thicknessPart && f.category !== "EDGING" ? name.replace(/^[\d.]+ *MM\b/i, thicknessPart) : name;
    if (damagePart) full = full.replace(/^(\S+)/, `$1 ${damagePart}`);
    if (f.side) full = full.replace(SIDE_IN_NAME, " ").replace(/ {2,}/g, " ").trim();
    if (f.side === "B/S") full = full.replace(/\s*(\([^()]*\))?$/, (_m, b) => ` B/S${b ? ` ${b}` : ""}`);
    return [full, brandPart].filter(Boolean).join(" ");
  }
  const category = f.category === "ACRYLIC SHEET" ? "ACRYLIC" : f.category?.trim();
  const color = [f.color?.trim(), f.colorCode?.trim()].filter(Boolean).join(" ");   // "ACRYLIC 2001"
  // a product named after its category: don't write it twice
  const sameName = f.category?.trim() === name;
  const written = sameName && category ? category : name;
  const saysCategory = sameName || (category === "ACRYLIC" && /\bACRYLIC\b/i.test(name));
  const words = category && COLOR_BEFORE_CATEGORY.includes(category)
    ? [sameName ? "" : name, color, category]
    : [written, saysCategory ? "" : category, color];
  // the typed name may already say B/S too
  const sidePart = f.side === "B/S" && !SIDE_IN_NAME.test(name) ? "B/S" : "";
  return [thicknessPart, damagePart, ...words, sidePart, brandPart].filter(Boolean).join(" ");
}

const NEW_FROM = Date.parse("2026-12-27T00:00:00Z");   // older products came with the first data loads
const NEW_DAYS = 30;
/** Shown with the New flag: added in the last 30 days. */
export const isNewProduct = (p: { createdAt?: string }) => {
  const at = Date.parse(p.createdAt ?? "");
  return at >= NEW_FROM && Date.now() - at < NEW_DAYS * 86_400_000;
};

/** A name with DAMAGE in it is always flagged damage (same rule as the backend's Product.flagDamageByName). */
export const isDamageName = (name?: string) => /\bDAMAG/i.test(name ?? "");

/** The name a board gets from its own fields, by the same rule as Full Name; none until a category is picked. */
export function autoBoardName(f: Partial<Product>): string | undefined {
  return f.category ? genFullName({ ...f, name: f.category }) : undefined;
}

/** False when somebody wrote the board's name by hand, so it must be kept. */
export function isAutoBoardName(f: Partial<Product>): boolean {
  const name = f.name?.trim().toUpperCase();
  return !name || name === f.category || name === autoBoardName(f)?.toUpperCase();
}

/** The form after a field changed: an automatic board name is rebuilt, a hand-written full one only gets the missing parts. */
export function withBoardName(f: Partial<Product>, auto: boolean): Partial<Product> {
  if (f.type !== "BOARD") return f;
  const name = auto ? autoBoardName(f) : startsWithSize(f) ? genFullName(f) : f.name;
  return name === f.name ? f : { ...f, name, nameBn: followBanglaName(f, name ?? "") };
}

/** Full Name of the form. */
export function formFullName(f: Partial<Product>, auto: boolean): string | undefined {
  return (f.type === "BOARD" && auto ? autoBoardName(f) : genFullName(f)) || undefined;
}

/** Required fields missing from a product form, in the same order the full editor checks them. */
export function missingProductFields(f: Partial<Product>, t: (s: string) => string): string[] {
  const isBoard = f.type === "BOARD";
  const isEdging = isBoard && f.category === "EDGING";
  const missing: string[] = [];
  if (!f.name)                        missing.push(t("Name"));
  if (isEdging && !f.edgingSize)      missing.push(t("Thickness"));
  if (isBoard && !isEdging && !f.thicknessMm) missing.push(t("Thickness"));
  if (isBoard && !f.category)         missing.push(t("Category"));
  if (isBoard && !f.supplierId)       missing.push(t("Supplier"));
  if (!f.unit)                        missing.push(t("Unit"));
  return missing;
}

/** The payload shape the backend expects: board-only fields cleared for hardware and vice versa. */
export function productSaveBody(f: Partial<Product>): Partial<Product> {
  const isBoard = f.type === "BOARD";
  const isEdging = isBoard && f.category === "EDGING";
  return {
    ...f,
    nameBn: f.nameBn?.trim() || banglaName(f.name) || undefined,   // left empty = filled from the name
    thicknessMm: isBoard && !isEdging ? f.thicknessMm : undefined,
    edgingSize: isEdging ? f.edgingSize : undefined,
    colorCode: isBoard ? f.colorCode : undefined,
    category: isBoard ? f.category : undefined,   // hardware has no category
    manufacturer: isBoard ? undefined : f.manufacturer?.trim() || undefined,   // hardware only
    productGroup: undefined,                       // name is read-only; the key is productGroupId
  };
}
