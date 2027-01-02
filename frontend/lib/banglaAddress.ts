// Bangla writing of an address typed in English: "House-62, Road-15, Block-C, Banani, Dhaka-1213" ->
// "হাউস-৬২, রোড-১৫, ব্লক-সি, বনানী, ঢাকা-১২১৩". Places and road words are listed here, common misspellings too;
// add a missing word to PLACES. Other words come from the name lists, the rest is written by sound.
import { banglaName, bySound, listedWord } from "@/lib/banglaName";

const PLACES: Record<string, string> = {
  "ABASHIK": "আবাসিক", "ABDULLABAG": "আব্দুল্লাহবাগ", "ADABOR": "আদাবর", "ADARSHANAGAR": "আদর্শনগর",
  "AFTAB": "আফতাব", "AFTABNAGAR": "আফতাবনগর", "AFTABNAGOR": "আফতাবনগর", "AFTABNOGOR": "আফতাবনগর",
  "AGARGAON": "আগারগাঁও", "AGRANI": "অগ্রণী", "AIRPORT": "এয়ারপোর্ট", "AJAM": "আজম", "AJOMPUR": "আজমপুর",
  "AKHRA": "আখড়া", "AKRA": "আখড়া", "AKUR": "আকুর", "AMAL": "আমল", "AMBBASE": "এম্বাসি", "AMBIA": "আম্বিয়া",
  "AMERACIA": "আমেরিকা", "AMLIN": "আমলিন", "AMTOLA": "আমতলা", "AMTOLI": "আমতলী", "ANKOR": "অঙ্কুর",
  "ANNDO": "অ্যান্ড", "ANSAR": "আনসার", "APARTMENT": "অ্যাপার্টমেন্ট", "APON": "আপন",
  "APPARMENT": "অ্যাপার্টমেন্ট", "APT": "অ্যাপার্টমেন্ট", "AR": "আর", "ARAM": "আরাম", "AREA": "এরিয়া",
  "ARJAT": "আরজত", "ASHOLIA": "আশুলিয়া", "ASHULIA": "আশুলিয়া", "ASULIYA": "আশুলিয়া", "ATISH": "অতীশ",
  "AV": "এভিনিউ", "AVE": "এভিনিউ", "AVENEUE": "এভিনিউ", "AVENUE": "এভিনিউ", "AVNW": "এভিনিউ", "AZAM": "আজম",
  "AZAMPUR": "আজমপুর", "AZIMPUR": "আজিমপুর", "BADDA": "বাড্ডা", "BADDHA": "বাড্ডা", "BAG": "বাগ",
  "BAGAN": "বাগান", "BAGERHAT": "বাগেরহাট", "BAGH": "বাগ", "BAGICHA": "বাগিচা", "BAGISCA": "বাগিচা",
  "BAGUN": "বেগুন", "BAGUNBARI": "বেগুনবাড়ি", "BAKERY": "বেকারি", "BALUGHAT": "বালুঘাট",
  "BANASCHREE": "বনশ্রী", "BANASREE": "বনশ্রী", "BANCHARAMPUR": "বাঞ্ছারামপুর", "BANGLA": "বাংলা",
  "BANGLADESH": "বাংলাদেশ", "BANGLAMOTOR": "বাংলামোটর", "BANGSHAL": "বংশাল", "BANOSERE": "বনশ্রী",
  "BANSREE": "বনশ্রী", "BARGUNA": "বরগুনা", "BARI": "বাড়ি", "BARIA": "বাড়িয়া", "BARISAL": "বরিশাল",
  "BARISHAL": "বরিশাল", "BARIYA": "বাড়িয়া", "BARIYAN": "বাড়িয়ান", "BASA": "বাসা", "BASABO": "বাসাবো",
  "BASEMENT": "বেসমেন্ট", "BASHABO": "বাসাবো", "BASHBO": "বাসাবো", "BASHUNDARA": "বসুন্ধরা",
  "BASHUNDHARA": "বসুন্ধরা", "BASTOLA": "বটতলা", "BASUNDARA": "বসুন্ধরা", "BASUNDHARA": "বসুন্ধরা",
  "BATA": "বাটা", "BATALY": "বাটালী", "BATARA": "ভাটারা", "BATEN": "বাতেন", "BAZAAR": "বাজার",
  "BAZER": "বাজার", "BEGUNBARI": "বেগুনবাড়ি", "BEHIND": "পিছনে", "BEKARY": "বেকারি", "BEKARYR": "বেকারির",
  "BESIDE": "পাশে", "BHABAN": "ভবন", "BHABON": "ভবন", "BHAI": "ভাই", "BHOBON": "ভবন", "BHOLA": "ভোলা",
  "BHULTA": "ভুলতা", "BIR": "বীর", "BIRULIYA": "বিরুলিয়া", "BIRUTTAM": "বীরউত্তম", "BISHWO": "বিশ্ব",
  "BISHWOROAD": "বিশ্বরোড", "BLDG": "বিল্ডিং", "BLOCK": "ব্লক", "BLUCK": "ব্লক", "BOATGHAT": "বোটঘাট",
  "BOGRA": "বগুড়া", "BOGURA": "বগুড়া", "BONAYON": "বনায়ন", "BONGSAL": "বংশাল", "BONORUPA": "বনরূপা",
  "BORO": "বড়", "BORUDA": "বরুড়া", "BOSILA": "বসিলা", "BOSILLA": "বসিলা", "BOTTALA": "বটতলা",
  "BOTTOLA": "বটতলা", "BOUNDARY": "বাউন্ডারি", "BRAHMANBARIA": "ব্রাহ্মণবাড়িয়া", "BRAMMON": "ব্রাহ্মণ",
  "BRIDGE": "ব্রিজ", "BRIGE": "ব্রিজ", "BUILDING": "বিল্ডিং", "BUSSTAND": "বাসস্ট্যান্ড", "CALBAT": "কালভার্ট",
  "CALVART": "কালভার্ট", "CANTONMENT": "ক্যান্টনমেন্ট", "CENTRA": "সেন্ট্রাল", "CENTRAL": "সেন্ট্রাল",
  "CHA": "চ", "CHAIRMAN": "চেয়ারম্যান", "CHAIRMANBARI": "চেয়ারম্যানবাড়ি", "CHANDO": "চন্দ্র",
  "CHANDONA": "চান্দনা", "CHANDPUR": "চাঁদপুর", "CHANDRA": "চন্দ্রা", "CHATTOGRAM": "চট্টগ্রাম",
  "CHAWDHARY": "চৌধুরী", "CHAWKBAZAR": "চকবাজার", "CHIST": "চিশতী", "CHITTAGONG": "চট্টগ্রাম",
  "CHOWDHARY": "চৌধুরী", "CHOWRASTA": "চৌরাস্তা", "CHOYON": "চয়ন", "CHUADANGA": "চুয়াডাঙ্গা",
  "CIRCULAR": "সার্কুলার", "CIRCULER": "সার্কুলার", "CIRCUS": "সার্কাস", "CITTAGO": "চট্টগ্রাম",
  "CLAB": "ক্লাব", "CLUB": "ক্লাব", "COLLEGE": "কলেজ", "COLONI": "কলোনি", "COLONY": "কলোনি",
  "COMILLA": "কুমিল্লা", "COMPLEX": "কমপ্লেক্স", "CONCORD": "কনকর্ড", "CONTRAT": "কন্ট্রাক্ট",
  "CORP": "কর্পোরেশন", "CORPORATION": "কর্পোরেশন", "COX": "কক্স", "COXS": "কক্স", "CR": "সিআর",
  "CTG": "চট্টগ্রাম", "CULTURE": "কালচার", "CULVERT": "কালভার্ট", "CUNIPARA": "কুনিপাড়া", "DADAR": "দাদার",
  "DAKSHIN": "দক্ষিণ", "DANMONDI": "ধানমন্ডি", "DEBIGANJ": "দেবীগঞ্জ", "DELTA": "ডেল্টা", "DEMRA": "ডেমরা",
  "DEWANBARI": "দেওয়ানবাড়ি", "DHAMRAI": "ধামরাই", "DHANM": "ধানমন্ডি", "DHANMONDI": "ধানমন্ডি",
  "DHOKHIN": "দক্ষিণ", "DIAGNOSTIC": "ডায়াগনস্টিক", "DIGONASTIC": "ডায়াগনস্টিক", "DILAN": "দিলান",
  "DILARA": "দিলারা", "DILKUSHA": "দিলকুশা", "DILU": "দিলু", "DINAJPUR": "দিনাজপুর", "DIPONKAR": "দীপঙ্কর",
  "DIST": "জেলা", "DISTRICT": "জেলা", "DOCTOR": "ডাক্তার", "DOHS": "ডিওএইচএস", "DOILERBAB": "দৈলেরবাগ",
  "DOKAN": "দোকান", "DOKHIN": "দক্ষিণ", "DOKKHIN": "দক্ষিণ", "DOKKIN": "দক্ষিণ", "DOKKINKHAN": "দক্ষিণখান",
  "DOMAR": "ডোমার", "DONIA": "দনিয়া", "DORTOR": "ডাক্তার", "DOTTO": "দত্ত", "DR": "ডাক্তার",
  "DUBOLHATI": "দুবলহাটি", "EAST": "ইস্ট", "ELAKA": "এলাকা", "EMBASSY": "এম্বাসি", "ENAYENT": "এনায়েত",
  "ENAYET": "এনায়েত", "EPZ": "ইপিজেড", "ER": "এর", "ESCATON": "ইস্কাটন", "ESHITA": "ঈশিতা",
  "ESKATON": "ইস্কাটন", "EXT": "এক্সটেনশন", "EXTENSION": "এক্সটেনশন", "EXTENTION": "এক্সটেনশন",
  "FAKIRAPOOL": "ফকিরাপুল", "FARIDPUR": "ফরিদপুর", "FARMGATE": "ফার্মগেট", "FARMVIEW": "ফার্মভিউ",
  "FAZIL": "ফাজিল", "FAZLUL": "ফজলুল", "FENI": "ফেনী", "FL": "ফ্লোর", "FLAT": "ফ্ল্যাট", "FLOR": "ফ্লোর",
  "FRONT": "ফ্রন্ট", "FT": "ফিট", "FULU": "ফুলু", "GA": "গ", "GABTOLI": "গাবতলী", "GAIBANDHA": "গাইবান্ধা",
  "GANAKBARI": "গণকবাড়ি", "GAOSUL": "গাউসুল", "GARDEN": "গার্ডেন", "GATE": "গেট", "GAUSIA": "গাউছিয়া",
  "GAUSUL": "গাউসুল", "GAWCIA": "গাউছিয়া", "GENDARIA": "গেন্ডারিয়া", "GF": "জিএফ", "GHA": "ঘ", "GHAT": "ঘাট",
  "GIRLS": "গার্লস", "GOLI": "গলি", "GOLLY": "গলি", "GOPALGANJ": "গোপালগঞ্জ", "GOSAIRHAT": "গোসাইরহাট",
  "GOSTHATIR": "গোস্তহাটির", "GROUND": "গ্রাউন্ড", "GULSAN": "গুলশান", "GULSHAN": "গুলশান",
  "GULSHON": "গুলশান", "HALIM": "হালিম", "HALIMA": "হালিমা", "HALL": "হল", "HARINAL": "হারিনাল",
  "HASEM": "হাশেম", "HASNABAD": "হাসনাবাদ", "HAT": "হাট", "HATIR": "হাতির", "HATIRPOOL": "হাতিরপুল",
  "HATIRPUL": "হাতিরপুল", "HATIRPULL": "হাতিরপুল", "HAUSE": "হাউস", "HAZIPARA": "হাজীপাড়া", "HEAD": "হেড",
  "HEIGHTS": "হাইটস", "HEMAYETPUR": "হেমায়েতপুর", "HIGH": "হাই", "HIJOL": "হিজল", "HOBIGONGJ": "হবিগঞ্জ",
  "HOBIGONJ": "হবিগঞ্জ", "HOLDING": "হোল্ডিং", "HOSPITAL": "হাসপাতাল", "HOTEL": "হোটেল", "HOUSE": "হাউস",
  "HOUSENO": "হাউস নং", "ICONIA": "আইকোনিয়া", "IDEAL": "আইডিয়াল", "JAFRI": "জাফরি", "JAHANGIR": "জাহাঙ্গীর",
  "JAMALPUR": "জামালপুর", "JAME": "জামে", "JAMGORA": "জামগড়া", "JASHORE": "যশোর", "JASOHRE": "যশোর",
  "JATRABARI": "যাত্রাবাড়ী", "JATTARA": "যাত্রা", "JAYGA": "জায়গা", "JELA": "জেলা", "JESSORE": "যশোর",
  "JHALOKATHI": "ঝালকাঠি", "JHEEL": "ঝিল", "JHEELPAR": "ঝিলপাড়", "JHENAIDAH": "ঝিনাইদহ", "JINJIRA": "জিনজিরা",
  "JOAR": "জোয়ার", "JOHURA": "জহুরা", "JOYDEBPUR": "জয়দেবপুর", "JOYPURHAT": "জয়পুরহাট", "JUBILEE": "জুবিলী",
  "JUNIPARA": "জুনিপাড়া", "KA": "ক", "KABBACOS": "কাব্যকস", "KABBAKASH": "কাব্যকস", "KABBKAS": "কাব্যকস",
  "KABBKOS": "কাব্যকস", "KABBOKAS": "কাব্যকস", "KABBOKASE": "কাব্যকস", "KABBOKASH": "কাব্যকস",
  "KABBOKOS": "কাব্যকস", "KABBOKSH": "কাব্যকস", "KACA": "কাঁচা", "KACHUKHET": "কচুক্ষেত", "KADAMALI": "কদমতলী",
  "KADAMTALI": "কদমতলী", "KAFRUL": "কাফরুল", "KAKRAIL": "কাকরাইল", "KALABAGAN": "কলাবাগান",
  "KALACHANDPUR": "কালাচাঁদপুর", "KALAMPUR": "কালামপুর", "KALIGANJ": "কালীগঞ্জ", "KALINDI": "কালিন্দী",
  "KALLYANPUR": "কল্যাণপুর", "KALONI": "কলোনি", "KALSHI": "কালশী", "KALSI": "কালশী", "KAMLAPUR": "কমলাপুর",
  "KANCHPUR": "কাঁচপুর", "KAORAN": "কাওরান", "KARWAN": "কাওরান", "KARWANBAZAR": "কাওরানবাজার",
  "KATHAL": "কাঁঠাল", "KATHPOTTI": "কাঠপট্টি", "KATHPOTTY": "কাঠপট্টি", "KAWRA": "কাওরান", "KAWRAN": "কাওরান",
  "KAWRANBAZAR": "কাওরানবাজার", "KERANIGANJ": "কেরানীগঞ্জ", "KERANIGONJ": "কেরানীগঞ্জ", "KHA": "খ",
  "KHALPAR": "খালপাড়", "KHALSI": "কালশী", "KHIKHET": "খিলক্ষেত", "KHILGAON": "খিলগাঁও", "KHILKHE": "খিলক্ষেত",
  "KHILKHET": "খিলক্ষেত", "KHULNA": "খুলনা", "KISHOREGANJ": "কিশোরগঞ্জ", "KITCHEN": "কিচেন", "KITTA": "কিত্তা",
  "KOCHUKHET": "কচুক্ষেত", "KOLABAGAN": "কলাবাগান", "KOLLANPUR": "কল্যাণপুর", "KOLONI": "কলোনি",
  "KOWRAN": "কাওরান", "KRISNOCURA": "কৃষ্ণচূড়া", "KUDDUS": "কুদ্দুস", "KUMILLA": "কুমিল্লা",
  "KURATOLI": "কুড়াতলী", "KURIGRAM": "কুড়িগ্রাম", "KURIL": "কুড়িল", "KUSHTIA": "কুষ্টিয়া", "LAKE": "লেক",
  "LAKSHMIPUR": "লক্ষ্মীপুর", "LALBAG": "লালবাগ", "LALBAGH": "লালবাগ", "LALMATIA": "লালমাটিয়া", "LANE": "লেন",
  "LEAN": "লেন", "LECK": "লেক", "LEVEL": "লেভেল", "LIFT": "লিফট", "MADANI": "মাদানী", "MADARIPUR": "মাদারীপুর",
  "MADINA": "মদিনা", "MADOVEPUR": "মাধবপুর", "MAGURA": "মাগুরা", "MAIN": "মেইন", "MAJER": "মাজার",
  "MAJOR": "মেজর", "MAJSID": "মসজিদ", "MA": "মা", "MALI": "মালী", "MALIBAG": "মালিবাগ", "MALIBAGH": "মালিবাগ",
  "MALITOLA": "মালিটোলা", "MALL": "মল", "MALUPARA": "মালুপাড়া", "MANDA": "মান্ডা", "MANDARI": "মান্দারী",
  "MANDIR": "মন্দির", "MANIKGANJ": "মানিকগঞ্জ", "MANIKGONJ": "মানিকগঞ্জ", "MANSION": "ম্যানশন",
  "MANSON": "ম্যানশন", "MASJID": "মসজিদ", "MATH": "মাঠ", "MATUAIL": "মাতুয়াইল", "MAWNA": "মাওনা",
  "MAYMINSHING": "ময়মনসিংহ", "MAZAR": "মাজার", "MEHERPUR": "মেহেরপুর", "MEMBER": "মেম্বার",
  "MERADIYA": "মেরাদিয়া", "MEZONET": "মেজোনেট", "MEZZANINE": "মেজোনেট", "MIDDLE": "মধ্য",
  "MIDFORD": "মিটফোর্ড", "MIRAZNAGOR": "মিরাজনগর", "MIROUR": "মিরপুর", "MODDHA": "মধ্য", "MODDHO": "মধ্য",
  "MODDO": "মধ্য", "MODEL": "মডেল", "MODHUMOTI": "মধুমতি", "MOFIZ": "মফিজ", "MOGBAAZAR": "মগবাজার",
  "MOGHBAZAR": "মগবাজার", "MOGHOLTULY": "মোগলটুলী", "MOHALLA": "মহল্লা", "MOHAMMADIA": "মোহাম্মদিয়া",
  "MOHAMMADPU": "মোহাম্মদপুর", "MOHILA": "মহিলা", "MOHOSIN": "মহসিন", "MOLLICK": "মল্লিক",
  "MOLLIKA": "মল্লিকা", "MONDIR": "মন্দির", "MONIPUR": "মনিপুর", "MONJEL": "মঞ্জিল", "MONOWARA": "মনোয়ারা",
  "MONWARA": "মনোয়ারা", "MOOR": "মোড়", "MOR": "মোড়", "MORE": "মোড়", "MORICHA": "মরিচা", "MOSJID": "মসজিদ",
  "MOSQUE": "মসজিদ", "MOTHBARI": "মঠবাড়ি", "MOTIJEEL": "মতিঝিল", "MOTIJEL": "মতিঝিল", "MOTIN": "মতিন",
  "MOTOR": "মোটর", "MOULVIBAZAR": "মৌলভীবাজার", "MUGDA": "মুগদা", "MUKTIJODAH": "মুক্তিযোদ্ধা",
  "MUKTIJODDHA": "মুক্তিযোদ্ধা", "MULTAKIN": "মুলতাকিন", "MULTIPLAN": "মাল্টিপ্ল্যান",
  "MUNSHIGANJ": "মুন্সিগঞ্জ", "MUNSHIGONJ": "মুন্সিগঞ্জ", "MYMENSING": "ময়মনসিংহ", "N": "এন", "NABAB": "নবাব",
  "NABINNAGOR": "নবীনগর", "NADDA": "নদ্দা", "NAGOR": "নগর", "NAGORI": "নাগরী", "NAKHAL": "নাখাল",
  "NAMAPARA": "নামাপাড়া", "NANDI": "নন্দী", "NANNU": "নান্নু", "NAOGAON": "নওগাঁ", "NARAIL": "নড়াইল",
  "NARAONGONJ": "নারায়ণগঞ্জ", "NARAYANGONJ": "নারায়ণগঞ্জ", "NARSINGDI": "নরসিংদী", "NATORE": "নাটোর",
  "NATUN": "নতুন", "NAVANA": "নাভানা", "NAWAB": "নবাব", "NAWABPUR": "নবাবপুর", "NAYIM": "নাঈম",
  "NAZIMNAGAR": "নাজিমনগর", "NEAR": "কাছে", "NETROKONA": "নেত্রকোনা", "NEW": "নিউ", "NEYOYA": "নেওয়া",
  "NIKETAN": "নিকেতন", "NIKUNJA": "নিকুঞ্জ", "NIKUNJO": "নিকুঞ্জ", "NILKHET": "নীলক্ষেত",
  "NILPHAMARI": "নীলফামারী", "NIMTALI": "নিমতলী", "NIMTOLA": "নিমতলা", "NOAB": "নবাব", "NOGODAR": "নগদার",
  "NOGOR": "নগর", "NONDIPARA": "নন্দীপাড়া", "NORTH": "নর্থ", "NOTH": "নর্থ", "NOTON": "নতুন", "NOTUN": "নতুন",
  "NOVO": "নভো", "NOYABAZAR": "নয়াবাজার", "NUMBER": "নম্বর", "NURJAHAN": "নূরজাহান", "OLD": "ওল্ড",
  "OPP": "বিপরীতে", "OPPOSITE": "বিপরীতে", "PAIK": "পাইক", "PAIKPARA": "পাইকপাড়া", "PALASHPUR": "পলাশপুর",
  "PALLABI": "পল্লবী", "PALLI": "পল্লী", "PALTAN": "পল্টন", "PANCHAGAR": "পঞ্চগড়", "PANNA": "পান্না",
  "PANTHAPATH": "পান্থপথ", "PANTHOPATH": "পান্থপথ", "PANTHPATH": "পান্থপথ", "PAR": "পাড়", "PARA": "পাড়া",
  "PARBATA": "পর্বতা", "PARBEJ": "পারভেজ", "PARK": "পার্ক", "PASCHIM": "পশ্চিম", "PASE": "পাশে",
  "PASHE": "পাশে", "PATUAKHALI": "পটুয়াখালী", "PATUATOLI": "পাটুয়াটুলী", "PC": "পিসি", "PICHONE": "পিছনে",
  "PIKUL": "পিকুল", "PIROJPUR": "পিরোজপুর", "PLAZA": "প্লাজা", "PLOT": "প্লট", "PO": "পোস্ট",
  "POINT": "পয়েন্ট", "POLICE": "পুলিশ", "POLLI": "পল্লী", "POR": "পর", "PORIBAGH": "পরীবাগ",
  "PORRBOTA": "পর্বতা", "POS": "পস", "POSCHIM": "পশ্চিম", "POST": "পোস্ট", "POSTOGOLA": "পোস্তগোলা",
  "PRIAKPARA": "প্রিয়াকপাড়া", "PRO": "প্রো", "PROBAL": "প্রবাল", "PROJECT": "প্রজেক্ট",
  "PROJEKT": "প্রজেক্ট", "PROP": "প্রো", "PS": "থানা", "PUKUR": "পুকুর", "PUL": "পুল", "PULL": "পুল",
  "PURANA": "পুরানা", "PURANO": "পুরানা", "PURBA": "পূর্ব", "PURBACHAL": "পূর্বাচল", "PURBACHUL": "পূর্বাচল",
  "PURBO": "পূর্ব", "RAHIMA": "রহিমা", "RAILWAY": "রেলওয়ে", "RAJAR": "রাজার", "RAJBARI": "রাজবাড়ী",
  "RAJONIGONDA": "রজনীগন্ধা", "RALGET": "রেলগেট", "RAMANA": "রমনা", "RAMNA": "রমনা", "RAMPURA": "রামপুরা",
  "RAOD": "রোড", "RASUL": "রাসুল", "RAYAR": "রায়ের", "RAYER": "রায়ের", "RAYERBAG": "রায়েরবাগ", "RD": "রোড",
  "RIAZ": "রিয়াজ", "RING": "রিং", "RIVER": "রিভার", "ROADNO": "রোড নং", "ROICH": "রইচ",
  "ROJONIGANDHA": "রজনীগন্ধা", "ROKEYA": "রোকেয়া", "ROLL": "রোল", "ROOD": "রোড", "ROOF": "রুফ", "ROOM": "রুম",
  "ROSUL": "রাসুল", "ROSULPUR": "রসুলপুর", "RUPAYAN": "রূপায়ণ", "RUPGANJ": "রূপগঞ্জ", "SACTOR": "সেক্টর",
  "SADAR": "সদর", "SADOR": "সদর", "SADORGHAT": "সদরঘাট", "SAHARA": "সাহারা", "SAIDNAGOR": "সাঈদনগর",
  "SALIMULLAH": "সলিমুল্লাহ", "SAMNE": "সামনে", "SARAK": "সড়ক", "SARANI": "সরণি", "SARKAR": "সরকার",
  "SARKAS": "সার্কাস", "SAROK": "সড়ক", "SARONI": "সরণি", "SATARKUL": "সাতারকুল", "SATERKUL": "সাতারকুল",
  "SATKHIRA": "সাতক্ষীরা", "SAYABITRI": "ছায়াবীথি", "SAYEDNAGOR": "সাঈদনগর", "SCHOOL": "স্কুল",
  "SEC": "সেক্টর", "SECTION": "সেকশন", "SECTOR": "সেক্টর", "SEGUN": "সেগুন", "SEGUNBAGICHA": "সেগুনবাগিচা",
  "SENPARA": "সেনপাড়া", "SENTRAL": "সেন্ট্রাল", "SERVICE": "সার্ভিস", "SHAGUN": "সেগুন", "SHAHBAG": "শাহবাগ",
  "SHAHBAGH": "শাহবাগ", "SHAHRIAR": "শাহরিয়ার", "SHAMPUR": "শ্যামপুর", "SHANTINAGAR": "শান্তিনগর",
  "SHANTINAGOR": "শান্তিনগর", "SHARANI": "সরণি", "SHARIATPUR": "শরীয়তপুর", "SHARIYATPUR": "শরীয়তপুর",
  "SHATARKUL": "সাতারকুল", "SHEKER": "শেখের", "SHEKHER": "শেখের", "SHEKHERTEK": "শেখেরটেক",
  "SHENPARA": "সেনপাড়া", "SHER": "শের", "SHERPUR": "শেরপুর", "SHEWRAPARA": "শেওড়াপাড়া",
  "SHIDDHESWARI": "সিদ্ধেশ্বরী", "SHOBUJBAG": "সবুজবাগ", "SHOIYAD": "সৈয়দ", "SHOLPO": "স্বল্প",
  "SHONIR": "শনির", "SHOP": "দোকান", "SHOPPING": "শপিং", "SHORONI": "সরণি", "SHURI": "শুঁড়ি",
  "SHYAMOLI": "শ্যামলী", "SIDDESHWARI": "সিদ্ধেশ্বরী", "SIDDHESWARI": "সিদ্ধেশ্বরী", "SIDDIQUE": "সিদ্দিক",
  "SIGNAL": "সিগনাল", "SIKDAR": "সিকদার", "SINGER": "সিঙ্গার", "SIPAIBADA": "সিপাইবাগ",
  "SIRAJGANJ": "সিরাজগঞ্জ", "SOCIETY": "সোসাইটি", "SODOR": "সদর", "SONARGAON": "সোনারগাঁও", "SONIR": "শনির",
  "SORKAR": "সরকার", "SORNI": "সরণি", "SOUT": "সাউথ", "SOUTH": "সাউথ", "SQUARE": "স্কয়ার",
  "SQUIRE": "স্কয়ার", "SREEPUR": "শ্রীপুর", "SREERAMPUR": "শ্রীরামপুর", "ST": "স্ট্রিট", "STAND": "স্ট্যান্ড",
  "STANDPLAZA": "স্ট্যান্ড প্লাজা", "STATION": "স্টেশন", "STREET": "স্ট্রিট", "STUDIUM": "স্টেডিয়াম",
  "SUIT": "স্যুট", "SUITE": "স্যুট", "SULAIMAN": "সুলাইমান", "SULTANGANJ": "সুলতানগঞ্জ",
  "SULTANGONJ": "সুলতানগঞ্জ", "SUNAMGANJ": "সুনামগঞ্জ", "SURI": "শুঁড়ি", "SUTRAPUR": "সূত্রাপুর", "TA": "টা",
  "TAJMAHAL": "তাজমহল", "TAJUDDEN": "তাজউদ্দীন", "TAJUDDIN": "তাজউদ্দীন", "TAKUR": "ঠাকুর",
  "TALTOLA": "তালতলা", "TALUKDAR": "তালুকদার", "TARADIN": "তারাদিন", "TASLIM": "তসলিম", "TEJAGON": "তেজগাঁও",
  "TEJGAON": "তেজগাঁও", "TEJGON": "তেজগাঁও", "TEJTURI": "তেজতুরী", "TELEPATTYMORE": "তেলপট্টি মোড়",
  "THAKURGAON": "ঠাকুরগাঁও", "THANA": "থানা", "THIMONI": "থিমোনি", "TK": "টিকে", "TOLA": "তলা", "TOLI": "তলী",
  "TOP": "টপ", "TOTOLA": "তলা", "TOWN": "টাউন", "TOWNHALL": "টাউনহল", "UDDAN": "উদ্যান", "UDYAN": "উদ্যান",
  "ULUKHOLA": "উলুখোলা", "UMES": "উমেশ", "UNION": "ইউনিয়ন", "UNIVERSITY": "বিশ্ববিদ্যালয়",
  "UPAZILA": "উপজেলা", "UPOZILA": "উপজেলা", "UTTAM": "উত্তম", "UTTAR": "উত্তর", "UTTARKHAN": "উত্তরখান",
  "UTTOM": "উত্তম", "UTTOR": "উত্তর", "UTTRA": "উত্তরা", "VAI": "ভাই", "VANGURA": "ভাঙ্গুড়া",
  "VENTURA": "ভেনচুরা", "VHOBON": "ভবন", "VILL": "গ্রাম", "VILLAGE": "গ্রাম", "VUIYA": "ভূঁইয়া",
  "WABDA": "ওয়াপদা", "WARD": "ওয়ার্ড", "WARI": "ওয়ারী", "WEST": "ওয়েস্ট", "WIRELESS": "ওয়্যারলেস",
  "WIRELESSGATE": "ওয়্যারলেসগেট", "WULON": "উলন", "ZAHAGGIR": "জাহাঙ্গীর", "ZAHANGIR": "জাহাঙ্গীর",
  "ZELLA": "জেলা", "ZIAUR": "জিয়াউর", "ZIGATOLA": "জিগাতলা", "ZILA": "জেলা", "ZINZIRA": "জিনজিরা",
  "ZONE": "জোন", "ZOO": "জু",
};

// ends of place names, longest first: KHALIPPUR -> খালিপ + পুর
const ENDINGS: [string, string][] = [
  ["NAGAR", "নগর"], ["NAGOR", "নগর"], ["BAZAR", "বাজার"], ["GANJ", "গঞ্জ"], ["GONJ", "গঞ্জ"], ["PARA", "পাড়া"], ["BARI", "বাড়ি"],
  ["TOLA", "তলা"], ["TOLI", "তলী"], ["GAON", "গাঁও"], ["KHALI", "খালী"], ["BAGH", "বাগ"], ["PUR", "পুর"], ["BAG", "বাগ"],
];

/** 1ST -> ১ম, 2ND -> ২য় ... */
function ordinal(n: number): string {
  const end = n > 10 ? "তম" : ["ম", "য়", "য়", "র্থ", "ম", "ষ্ঠ", "ম", "ম", "ম", "ম"][n - 1] ?? "";
  return n + end;
}

// in a place name T and D are mostly ত and দ (the name speller, made for brands, writes ট and ড)
const placeSound = (word: string) => bySound(word).replace(/(?<!স্)ট/g, "ত").replace(/ড/g, "দ");

function placeWord(tok: string): string {
  const word = tok.toUpperCase();
  const known = PLACES[word] ?? listedWord(word);
  if (known) return known;
  if (word.length <= 3 || !/[AEIOUY]/.test(word)) return banglaName(word);   // letters read one by one: EPZ
  const end = ENDINGS.find(([e]) => word.endsWith(e) && word.length >= e.length + 3);
  if (!end) return placeSound(word);
  const start = word.slice(0, -end[0].length);
  return (PLACES[start] ?? listedWord(start) ?? placeSound(start)) + end[1];
}

export function banglaAddress(address?: string | null): string {
  return (address ?? "")
    .replace(/(\d+)\s?(?:st|nd|rd|th)\b/gi, (_, n) => ordinal(Number(n)))
    .replace(/\bR\/A\b/gi, "আ/এ").replace(/\bC\/A\b/gi, "বা/এ").replace(/\bI\/A\b/gi, "শি/এ")
    .replace(/ r (?=[a-z])/g, "র ")   // "Jamuna r pase"
    .replace(/(?<!\/)\bR(?=\s?[#:-]\s?\d)/g, "রোড").replace(/(?<!\/)\b[HU](?=\s?[#:-]\s?\d)/g, (c) => (c === "H" ? "হাউস" : "ইউনিট"))
    .replace(/\bH(?=\d)/g, "হাউস-").replace(/\bR(?=\d)/g, "রোড-")
    .replace(/[A-Za-z]+(?:'s)?/g, (tok) => placeWord(tok.replace(/'s$/i, "")))
    .replace(/ & /g, " ও ")
    .replace(/[0-9]/g, (d) => "০১২৩৪৫৬৭৮৯"[Number(d)])
    .replace(/(\s+[.,]+)+\s*$/, "")   // " . ." left by the old software
    .trim()
    .slice(0, 400);   // column size
}

/** The Bangla address to keep when the English one changes: follows it until the user writes their own. */
export function followBanglaAddress(prev: { address?: string; addressBn?: string }, address: string): string {
  const bn = prev.addressBn?.trim();
  return !bn || bn === banglaAddress(prev.address) ? banglaAddress(address) : prev.addressBn!;
}

/** Bangla of an address used for this customer: their own corrected one when it is their address. */
export function customerAddressBn(address: string, c?: { address?: string; addressBn?: string }): string {
  return c?.addressBn && address.trim().toUpperCase() === (c.address ?? "").trim().toUpperCase() ? c.addressBn : banglaAddress(address);
}
