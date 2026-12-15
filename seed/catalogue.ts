/**
 * Block & Sole demo catalogue: the single source for development seed data, the image manifest
 * and the image prompts. Run `node seed/build.ts` after editing.
 *
 * Every brand and product here is INVENTED. Product images are original AI-generated pictures,
 * so the spec (section 7) forbids real brand names on them. Real brands are added in admin
 * once we hold licensed photos.
 */

export type Gender = 'MEN' | 'WOMEN' | 'UNISEX' | 'KIDS';
export type AgeGroup = 'BIG_KIDS' | 'LITTLE_KIDS' | 'INFANT_TODDLER';
export type TaxCategory = 'FOOTWEAR_ADULT' | 'FOOTWEAR_CHILD' | 'APPAREL_ADULT' | 'APPAREL_CHILD' | 'ACCESSORY';
export type SizeRun = 'MEN_US' | 'WOMEN_US' | 'BIG_KIDS' | 'LITTLE_KIDS' | 'TODDLER' | 'CLOTHING' | 'KIDS_CLOTHING' | 'SOCKS' | 'ONE_SIZE';
export type Kind = 'shoe' | 'boot' | 'sandal' | 'apparel' | 'accessory';
export type FilterColour =
  | 'black' | 'white' | 'grey' | 'beige' | 'brown' | 'red' | 'orange' | 'yellow'
  | 'green' | 'blue' | 'navy' | 'purple' | 'pink' | 'multi';

export interface Colourway {
  name: string;
  filter: FilterColour;
  /** What the picture should show: colours and materials, for the image prompt. */
  look: string;
  price: number;
  sale?: number;
  cost: number;
}

export interface Product {
  name: string;
  brand: string;
  gender: Gender;
  ageGroup?: AgeGroup;
  kind: Kind;
  /** Noun used in prompts, e.g. "low-top court sneaker". */
  shape: string;
  categories: string[];
  activity?: string;
  description: string;
  upper?: string;
  sole?: string;
  closure?: string;
  cushioning?: string;
  waterproof?: boolean;
  fit?: string;
  tags: string[];
  sizes: SizeRun;
  widths?: string[];
  tax: TaxCategory;
  /** Days from seed time; negative = already released. Positive makes it "Coming soon". */
  releaseInDays?: number;
  /** Feature products get a fuller gallery (front, back, top, lifestyle). */
  feature?: boolean;
  colourways: Colourway[];
}

export const BRANDS = [
  { name: 'Northline', description: 'Running and trail shoes tested on Canadian winters.', featured: true },
  { name: 'Kestrel Athletics', description: 'Court and training shoes with a quick, low-to-the-ground feel.', featured: true },
  { name: 'Halden', description: 'Leather boots and dress shoes made to be resoled.', featured: true },
  { name: 'Vantor', description: 'Basketball shoes built for hard indoor courts.', featured: true },
  { name: 'Rue Seven', description: 'Lifestyle sneakers inspired by late-night city streets.', featured: true },
  { name: 'Mapleform', description: 'Everyday walking shoes with an easy, roomy fit.', featured: false },
  { name: 'Stridewell', description: 'Max-cushion road running for long distances.', featured: true },
  { name: 'Ironbark', description: 'Workwear boots with safety toes and slip-resistant soles.', featured: false },
  { name: 'Lumen Court', description: 'Clean, minimalist leather sneakers.', featured: true },
  { name: 'Paloma', description: "Women's flats, heels and sandals with cushioned footbeds.", featured: false },
  { name: 'Tidewalk', description: 'Slides, clogs and sandals for after the game.', featured: false },
  { name: 'Corvid Skate', description: 'Suede skate shoes with vulcanised soles.', featured: true },
  { name: 'Summit & Pine', description: 'Hiking boots and outdoor gear for four seasons.', featured: false },
  { name: 'Brightloop', description: 'Kids shoes with easy-on straps and room to grow.', featured: false },
  { name: 'Alder Studio', description: 'Fleece, tees and outerwear in muted colours.', featured: false },
  { name: 'Fieldhouse', description: 'Socks, bags and accessories for everyday training.', featured: false },
];

const ADULT_SNEAKER = { upper: 'Leather and textile', sole: 'Rubber', closure: 'Laces', tax: 'FOOTWEAR_ADULT' as const };

export const PRODUCTS: Product[] = [
  // ---------------- Men ----------------
  {
    name: 'Courtline 84', brand: 'Lumen Court', gender: 'MEN', kind: 'shoe', shape: 'low-top leather court sneaker',
    categories: ['men/sneakers', 'men/lifestyle', 'sneakers/low-top', 'sneakers/retro'], activity: 'Lifestyle',
    description: 'A clean leather court shoe with a cupsole and perforated toe. The pair that goes with everything.',
    ...ADULT_SNEAKER, upper: 'Full-grain leather', cushioning: 'Foam insole', fit: 'Runs true to size.',
    tags: ['court', 'leather', 'classic', 'white sneakers'], sizes: 'MEN_US', widths: ['STANDARD', 'WIDE'], feature: true,
    colourways: [
      { name: 'Triple White', filter: 'white', look: 'all white smooth leather upper, white midsole, white laces', price: 129.99, cost: 52 },
      { name: 'White / Forest', filter: 'green', look: 'white leather upper with deep forest green heel tab and side panel, off-white midsole', price: 129.99, cost: 52 },
      { name: 'Black / Gum', filter: 'black', look: 'black leather upper, black laces, tan gum rubber outsole', price: 134.99, sale: 99.99, cost: 54 },
    ],
  },
  {
    name: 'Night Runner 2', brand: 'Rue Seven', gender: 'MEN', kind: 'shoe', shape: 'retro running-style lifestyle sneaker',
    categories: ['men/sneakers', 'men/lifestyle', 'sneakers/retro', 'sneakers/low-top'], activity: 'Lifestyle',
    description: 'Layered suede and mesh on a chunky retro runner sole. Reflective hits for after dark.',
    ...ADULT_SNEAKER, upper: 'Suede and mesh', cushioning: 'EVA midsole', fit: 'Runs true to size.',
    tags: ['retro runner', 'suede', 'chunky'], sizes: 'MEN_US', feature: true,
    colourways: [
      { name: 'Sage / Bone', filter: 'green', look: 'sage green suede overlays on bone white mesh, chunky cream midsole', price: 149.99, cost: 60 },
      { name: 'Slate / Volt', filter: 'grey', look: 'slate grey suede and mesh with small neon yellow accents, grey midsole', price: 149.99, sale: 112.49, cost: 60 },
    ],
  },
  {
    name: 'Tempo Glide', brand: 'Stridewell', gender: 'MEN', kind: 'shoe', shape: 'max-cushion road running shoe',
    categories: ['men/running', 'men/sneakers', 'sneakers/low-top'], activity: 'Running',
    description: 'A soft, rockered ride for long road miles, with an engineered mesh upper that breathes.',
    upper: 'Engineered mesh', sole: 'Rubber outsole', closure: 'Laces', cushioning: 'Max cushion foam', fit: 'Roomy toe box.',
    tags: ['running', 'road', 'cushioned', 'marathon'], sizes: 'MEN_US', widths: ['STANDARD', 'WIDE'], tax: 'FOOTWEAR_ADULT', feature: true,
    colourways: [
      { name: 'Ice Blue / Coral', filter: 'blue', look: 'pale ice blue mesh upper, thick white foam midsole, coral orange heel and lace loops', price: 189.99, cost: 76 },
      { name: 'Black / Orange', filter: 'black', look: 'black mesh upper, black thick foam midsole, bright orange accents', price: 189.99, cost: 76 },
    ],
  },
  {
    name: 'Daily Trainer 9', brand: 'Northline', gender: 'MEN', kind: 'shoe', shape: 'everyday neutral running shoe',
    categories: ['men/running', 'men/sneakers'], activity: 'Running',
    description: 'Balanced cushioning for easy runs and everyday miles. Durable rubber where you need it.',
    upper: 'Knit mesh', sole: 'Rubber', closure: 'Laces', cushioning: 'Responsive foam', fit: 'Runs true to size.',
    tags: ['running', 'daily trainer'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [
      { name: 'Navy / White', filter: 'navy', look: 'navy blue knit upper, white midsole, white logo-free side stripes', price: 159.99, sale: 119.99, cost: 64 },
    ],
  },
  {
    name: 'Ridgeback Trail', brand: 'Northline', gender: 'MEN', kind: 'shoe', shape: 'trail running shoe with aggressive lugs',
    categories: ['men/trail', 'men/running', 'men/hiking'], activity: 'Trail running',
    description: 'Deep 5 mm lugs and a rock plate for technical trails. Waterproof membrane keeps feet dry.',
    upper: 'Ripstop textile with waterproof membrane', sole: 'Lugged rubber', closure: 'Laces', cushioning: 'Firm foam with rock plate', waterproof: true,
    fit: 'Snug heel, consider half size up for thick socks.', tags: ['trail', 'waterproof', 'hiking'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT', feature: true,
    colourways: [
      { name: 'Moss / Ember', filter: 'green', look: 'dark moss green ripstop upper, black lugged outsole, burnt orange toe bumper', price: 199.99, cost: 82 },
      { name: 'Charcoal / Sky', filter: 'grey', look: 'charcoal grey ripstop upper, black lugged outsole, light sky blue accents', price: 199.99, cost: 82 },
    ],
  },
  {
    name: 'Hardwood Elite', brand: 'Vantor', gender: 'MEN', kind: 'shoe', shape: 'high-top basketball shoe',
    categories: ['men/basketball', 'men/sneakers', 'sneakers/high-top'], activity: 'Basketball',
    description: 'A supportive high-top with a wide base, herringbone traction and responsive forefoot cushioning.',
    upper: 'Synthetic and mesh', sole: 'Herringbone rubber', closure: 'Laces and ankle strap', cushioning: 'Forefoot air-style unit', fit: 'Runs narrow; wide feet go half size up.',
    tags: ['basketball', 'high-top', 'court'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT', feature: true,
    colourways: [
      { name: 'Royal / White', filter: 'blue', look: 'royal blue synthetic upper, white midsole, translucent blue outsole', price: 209.99, cost: 88 },
      { name: 'Black / Gold', filter: 'black', look: 'black synthetic upper, black midsole, metallic gold accents on heel', price: 209.99, cost: 88 },
    ],
  },
  {
    name: 'Fastbreak Low', brand: 'Vantor', gender: 'MEN', kind: 'shoe', shape: 'low-top basketball shoe',
    categories: ['men/basketball', 'sneakers/low-top'], activity: 'Basketball',
    description: 'A light low-top for quick guards, with a stable heel counter and grippy outsole.',
    upper: 'Mesh with TPU overlays', sole: 'Rubber', closure: 'Laces', cushioning: 'Responsive foam', fit: 'Runs true to size.',
    tags: ['basketball', 'low-top'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [
      { name: 'Red / Black', filter: 'red', look: 'bright red mesh upper with black overlays, black midsole', price: 159.99, sale: 119.99, cost: 66 },
    ],
  },
  {
    name: 'Kickflip Pro', brand: 'Corvid Skate', gender: 'UNISEX', kind: 'shoe', shape: 'low-top suede skate shoe with vulcanised sole',
    categories: ['men/skate', 'women/sneakers', 'men/sneakers', 'sneakers/low-top', 'sneakers/minimalist'], activity: 'Skate',
    description: 'Durable suede, a padded collar and a grippy vulcanised sole for board feel.',
    upper: 'Suede and canvas', sole: 'Vulcanised rubber', closure: 'Laces', cushioning: 'Cupped insole', fit: 'Runs true to size.',
    tags: ['skate', 'suede', 'vulc'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT', feature: true,
    colourways: [
      { name: 'Black / White', filter: 'black', look: 'black suede and canvas upper, white vulcanised sidewall, black laces', price: 89.99, cost: 34 },
      { name: 'Mustard', filter: 'yellow', look: 'mustard yellow suede upper, off-white vulcanised sidewall, gum outsole', price: 89.99, sale: 67.49, cost: 34 },
      { name: 'Navy / Gum', filter: 'navy', look: 'navy suede upper, cream sidewall, tan gum outsole', price: 89.99, cost: 34 },
    ],
  },
  {
    name: 'Canvas Hi 70', brand: 'Corvid Skate', gender: 'UNISEX', kind: 'shoe', shape: 'high-top canvas sneaker with rubber toe cap',
    categories: ['men/sneakers', 'women/sneakers', 'sneakers/high-top', 'sneakers/retro'], activity: 'Lifestyle',
    description: 'A heavyweight canvas high-top with a rubber toe cap and contrast stitching.',
    upper: 'Canvas', sole: 'Vulcanised rubber', closure: 'Laces', cushioning: 'Foam insole', fit: 'Runs half size large.',
    tags: ['canvas', 'high-top', 'classic'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [
      { name: 'Parchment', filter: 'beige', look: 'cream parchment canvas high-top, cream rubber toe cap, black contrast stitching', price: 84.99, cost: 30 },
      { name: 'Black', filter: 'black', look: 'black canvas high-top, white rubber toe cap and sidewall', price: 84.99, cost: 30 },
    ],
  },
  {
    name: 'Baseline Tennis', brand: 'Kestrel Athletics', gender: 'MEN', kind: 'shoe', shape: 'tennis court shoe',
    categories: ['men/tennis', 'men/sneakers'], activity: 'Tennis',
    description: 'Lateral support and a durable toe drag guard for hard courts.',
    upper: 'Mesh and synthetic', sole: 'Herringbone rubber', closure: 'Laces', cushioning: 'Foam', fit: 'Runs true to size.',
    tags: ['tennis', 'court'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'White / Navy', filter: 'white', look: 'white mesh upper with navy blue overlays, white midsole', price: 139.99, cost: 56 }],
  },
  {
    name: 'Circuit TR', brand: 'Kestrel Athletics', gender: 'MEN', kind: 'shoe', shape: 'cross-training gym shoe with flat stable sole',
    categories: ['men/training', 'men/sneakers'], activity: 'Training',
    description: 'A flat, stable platform for lifting, with enough flex for short runs and jumps.',
    upper: 'Woven textile', sole: 'Rubber', closure: 'Laces', cushioning: 'Firm foam', fit: 'Runs true to size.',
    tags: ['gym', 'training', 'crossfit'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Grey / Lime', filter: 'grey', look: 'heather grey woven upper, white midsole, lime green heel clip', price: 129.99, cost: 52 }],
  },
  {
    name: 'Cityline Walk', brand: 'Mapleform', gender: 'MEN', kind: 'shoe', shape: 'comfortable leather walking shoe',
    categories: ['men/walking'], activity: 'Walking',
    description: 'A roomy leather walking shoe with a removable cushioned footbed.',
    upper: 'Leather', sole: 'Rubber', closure: 'Laces', cushioning: 'Removable cushioned footbed', fit: 'Generous fit.',
    tags: ['walking', 'comfort'], sizes: 'MEN_US', widths: ['STANDARD', 'WIDE'], tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Walnut', filter: 'brown', look: 'walnut brown smooth leather upper, dark brown rubber sole', price: 119.99, cost: 46 }],
  },
  {
    name: 'Fieldstone Hiker', brand: 'Summit & Pine', gender: 'MEN', kind: 'boot', shape: 'mid-height waterproof hiking boot',
    categories: ['men/hiking', 'men/boots'], activity: 'Hiking',
    description: 'Waterproof nubuck, a supportive mid cut and a lugged outsole for muddy trails.',
    upper: 'Waterproof nubuck', sole: 'Lugged rubber', closure: 'Laces with hooks', cushioning: 'EVA midsole', waterproof: true,
    fit: 'Runs true to size.', tags: ['hiking', 'waterproof', 'boots'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Tan / Olive', filter: 'brown', look: 'tan nubuck upper with olive green textile collar, black lugged sole, red laces', price: 219.99, cost: 90 }],
  },
  {
    name: 'Foreman 6"', brand: 'Ironbark', gender: 'MEN', kind: 'boot', shape: '6-inch leather work boot with safety toe',
    categories: ['men/work', 'men/boots'], activity: 'Work',
    description: 'CSA-style composite toe, slip-resistant sole and waterproof leather for long shifts.',
    upper: 'Waterproof leather', sole: 'Slip-resistant rubber', closure: 'Laces', cushioning: 'Anti-fatigue footbed', waterproof: true,
    fit: 'Roomy toe box.', tags: ['work boots', 'safety toe', 'waterproof'], sizes: 'MEN_US', widths: ['STANDARD', 'WIDE'], tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Wheat', filter: 'beige', look: 'wheat tan nubuck leather 6-inch work boot, padded collar, thick dark rubber lug sole', price: 239.99, cost: 98 }],
  },
  {
    name: 'Snowbank Parka Boot', brand: 'Summit & Pine', gender: 'MEN', kind: 'boot', shape: 'insulated winter boot rated to -40',
    categories: ['men/winter-boots', 'men/boots'], activity: 'Winter',
    description: 'Insulated to -40 °C with a removable felt liner and a grippy winter rubber sole.',
    upper: 'Waterproof leather and nylon', sole: 'Winter rubber', closure: 'Laces and drawcord', cushioning: 'Felt liner', waterproof: true,
    fit: 'Size up for thick socks.', tags: ['winter', 'insulated', 'snow'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Black', filter: 'black', look: 'black leather and nylon tall winter boot, faux fur collar, chunky black rubber sole', price: 249.99, sale: 199.99, cost: 104 }],
  },
  {
    name: 'Westmount Chelsea', brand: 'Halden', gender: 'MEN', kind: 'boot', shape: 'leather Chelsea boot',
    categories: ['men/boots', 'men/dress-shoes'], activity: 'Dress',
    description: 'A sleek Chelsea boot in polished leather with elastic gores and a Goodyear-welted sole.',
    upper: 'Polished leather', sole: 'Leather and rubber', closure: 'Pull-on', cushioning: 'Leather insole', fit: 'Runs half size large.',
    tags: ['chelsea', 'leather', 'dress boots'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT', feature: true,
    colourways: [{ name: 'Espresso', filter: 'brown', look: 'dark espresso brown polished leather Chelsea boot, black elastic side gore, stacked heel', price: 279.99, cost: 112 }],
  },
  {
    name: 'Rideau Loafer', brand: 'Halden', gender: 'MEN', kind: 'shoe', shape: 'leather penny loafer',
    categories: ['men/loafers', 'men/dress-shoes'], activity: 'Dress',
    description: 'A softly structured penny loafer that works with suits and jeans alike.',
    upper: 'Leather', sole: 'Leather', closure: 'Slip-on', fit: 'Runs true to size.', tags: ['loafers', 'dress'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Black', filter: 'black', look: 'black polished leather penny loafer with strap across the vamp', price: 199.99, cost: 80 }],
  },
  {
    name: 'Recovery Slide', brand: 'Tidewalk', gender: 'UNISEX', kind: 'sandal', shape: 'cushioned recovery slide sandal',
    categories: ['men/slides', 'women/slides', 'men/sandals', 'women/sandals'], activity: 'Recovery',
    description: 'A thick, soft foam slide for after workouts and around the house.',
    upper: 'Foam strap', sole: 'Foam', closure: 'Slip-on', cushioning: 'Thick recovery foam', fit: 'Whole sizes only; size up if between.',
    tags: ['slides', 'recovery'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [
      { name: 'Bone', filter: 'beige', look: 'one-piece moulded foam slide in bone off-white, thick sole', price: 59.99, cost: 18 },
      { name: 'Charcoal', filter: 'grey', look: 'one-piece moulded foam slide in charcoal grey, thick sole', price: 59.99, sale: 44.99, cost: 18 },
    ],
  },
  {
    name: 'Harbour Clog', brand: 'Tidewalk', gender: 'UNISEX', kind: 'sandal', shape: 'moulded foam clog with heel strap',
    categories: ['men/clogs', 'women/clogs'], activity: 'Lifestyle',
    description: 'A light, ventilated clog with a pivoting heel strap. Easy to rinse clean.',
    upper: 'Moulded foam', sole: 'Foam', closure: 'Slip-on with heel strap', fit: 'Roomy fit.', tags: ['clogs'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Lagoon', filter: 'blue', look: 'teal lagoon blue moulded foam clog with ventilation holes and heel strap', price: 64.99, cost: 20 }],
  },
  {
    name: 'Cabin Slipper', brand: 'Mapleform', gender: 'MEN', kind: 'shoe', shape: 'suede moccasin slipper with fleece lining',
    categories: ['men/slippers'], activity: 'Lounge',
    description: 'Suede moccasin slipper with a cosy fleece lining and indoor-outdoor sole.',
    upper: 'Suede', sole: 'Rubber', closure: 'Slip-on', cushioning: 'Fleece lining', fit: 'Runs true to size.', tags: ['slippers'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Chestnut', filter: 'brown', look: 'chestnut brown suede moccasin slipper with cream fleece lining', price: 79.99, cost: 28 }],
  },
  {
    name: 'Fairway Spike', brand: 'Kestrel Athletics', gender: 'MEN', kind: 'shoe', shape: 'spiked golf shoe',
    categories: ['men/golf'], activity: 'Golf',
    description: 'Waterproof golf shoe with replaceable spikes and a stable platform for your swing.',
    upper: 'Waterproof synthetic leather', sole: 'TPU with spikes', closure: 'Laces', waterproof: true, fit: 'Runs true to size.',
    tags: ['golf', 'waterproof'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'White / Grey', filter: 'white', look: 'white synthetic leather golf shoe with grey accents and small spikes on sole', price: 169.99, cost: 68 }],
  },
  {
    name: 'Pitch Control FG', brand: 'Kestrel Athletics', gender: 'MEN', kind: 'shoe', shape: 'firm-ground soccer cleat',
    categories: ['men/cleats'], activity: 'Soccer',
    description: 'A thin, textured upper for touch and a firm-ground stud plate for grip on grass.',
    upper: 'Textured synthetic', sole: 'Firm-ground studs', closure: 'Laces', fit: 'Snug fit.', tags: ['cleats', 'soccer'], sizes: 'MEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Electric Blue', filter: 'blue', look: 'electric blue textured soccer cleat with white studs', price: 149.99, cost: 60 }],
  },
  {
    name: 'Night Runner 2 "Afterhours"', brand: 'Rue Seven', gender: 'UNISEX', kind: 'shoe', shape: 'retro running-style lifestyle sneaker, limited edition',
    categories: ['sneakers/limited-edition', 'men/sneakers', 'women/sneakers', 'sneakers/retro'], activity: 'Lifestyle',
    description: 'A limited run in midnight suede with a reflective 3M-style overlay that lights up under flash.',
    ...ADULT_SNEAKER, upper: 'Suede and reflective mesh', cushioning: 'EVA midsole', fit: 'Runs true to size.',
    tags: ['limited', 'release', 'reflective'], sizes: 'MEN_US', releaseInDays: 12, feature: true,
    colourways: [{ name: 'Midnight / Reflect', filter: 'navy', look: 'midnight navy suede with silver reflective mesh panels, black midsole', price: 189.99, cost: 70 }],
  },
  {
    name: 'Vantor Elevate 1 "Rookie"', brand: 'Vantor', gender: 'UNISEX', kind: 'shoe', shape: 'retro high-top basketball sneaker, limited release',
    categories: ['sneakers/limited-edition', 'men/basketball', 'sneakers/high-top', 'sneakers/retro'], activity: 'Basketball',
    description: 'A heritage high-top returns in a two-tone leather colourway. Limited quantities.',
    upper: 'Leather', sole: 'Rubber cupsole', closure: 'Laces', cushioning: 'Foam', fit: 'Runs true to size.',
    tags: ['limited', 'release', 'retro', 'high-top'], sizes: 'MEN_US', releaseInDays: 30, tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Cream / Burgundy', filter: 'red', look: 'cream leather high-top with burgundy red overlays and ankle collar, off-white sole', price: 229.99, cost: 92 }],
  },

  // ---------------- Women ----------------
  {
    name: 'Courtline 84', brand: 'Lumen Court', gender: 'WOMEN', kind: 'shoe', shape: "women's low-top leather court sneaker",
    categories: ['women/sneakers', 'women/lifestyle', 'sneakers/low-top'], activity: 'Lifestyle',
    description: 'Our clean leather court shoe on a women’s last, with a slightly slimmer heel.',
    ...ADULT_SNEAKER, upper: 'Full-grain leather', cushioning: 'Foam insole', fit: 'Runs true to size.',
    tags: ['court', 'leather', 'white sneakers'], sizes: 'WOMEN_US',
    colourways: [
      { name: 'White / Blush', filter: 'pink', look: 'white leather upper with soft blush pink heel tab, white sole', price: 129.99, cost: 52 },
      { name: 'Triple White', filter: 'white', look: 'all white smooth leather upper, white midsole, white laces', price: 129.99, cost: 52 },
    ],
  },
  {
    name: 'Tempo Glide', brand: 'Stridewell', gender: 'WOMEN', kind: 'shoe', shape: "women's max-cushion road running shoe",
    categories: ['women/running', 'women/sneakers'], activity: 'Running',
    description: 'Our softest road shoe on a women’s fit, with a secure heel and breathable mesh.',
    upper: 'Engineered mesh', sole: 'Rubber outsole', closure: 'Laces', cushioning: 'Max cushion foam', fit: 'Runs true to size.',
    tags: ['running', 'road', 'cushioned'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT', feature: true,
    colourways: [
      { name: 'Lilac / Peach', filter: 'purple', look: 'soft lilac mesh upper, thick white foam midsole, peach accents', price: 189.99, cost: 76 },
      { name: 'White / Mint', filter: 'white', look: 'white mesh upper, thick white foam midsole, mint green accents', price: 189.99, sale: 142.49, cost: 76 },
    ],
  },
  {
    name: 'Daily Trainer 9', brand: 'Northline', gender: 'WOMEN', kind: 'shoe', shape: "women's everyday running shoe",
    categories: ['women/running', 'women/training'], activity: 'Running',
    description: 'Balanced cushioning for easy runs and gym days.',
    upper: 'Knit mesh', sole: 'Rubber', closure: 'Laces', cushioning: 'Responsive foam', fit: 'Runs true to size.',
    tags: ['running', 'daily trainer'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Berry', filter: 'pink', look: 'berry pink knit upper, white midsole', price: 159.99, cost: 64 }],
  },
  {
    name: 'Ridgeback Trail', brand: 'Northline', gender: 'WOMEN', kind: 'shoe', shape: "women's waterproof trail running shoe",
    categories: ['women/trail', 'women/hiking'], activity: 'Trail running',
    description: 'Lugged, protective and waterproof for rough, wet trails.',
    upper: 'Ripstop textile with waterproof membrane', sole: 'Lugged rubber', closure: 'Laces', cushioning: 'Firm foam with rock plate', waterproof: true,
    fit: 'Runs true to size.', tags: ['trail', 'waterproof'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Teal / Plum', filter: 'green', look: 'deep teal ripstop upper, black lugged outsole, plum purple accents', price: 199.99, cost: 82 }],
  },
  {
    name: 'Studio Flex', brand: 'Kestrel Athletics', gender: 'WOMEN', kind: 'shoe', shape: "women's lightweight training shoe",
    categories: ['women/training', 'women/sneakers'], activity: 'Training',
    description: 'A light, flexible trainer for studio classes, HIIT and short runs.',
    upper: 'Knit', sole: 'Rubber', closure: 'Laces', cushioning: 'Light foam', fit: 'Runs true to size.', tags: ['gym', 'training'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Black / Rose Gold', filter: 'black', look: 'black knit upper, black sole, rose gold eyelets and heel tab', price: 119.99, sale: 89.99, cost: 46 }],
  },
  {
    name: 'Platform Court', brand: 'Rue Seven', gender: 'WOMEN', kind: 'shoe', shape: "women's platform leather sneaker",
    categories: ['women/sneakers', 'women/lifestyle', 'sneakers/low-top'], activity: 'Lifestyle',
    description: 'A stacked platform sole adds height to a smooth leather court silhouette.',
    ...ADULT_SNEAKER, upper: 'Leather', cushioning: 'Foam', fit: 'Runs true to size.', tags: ['platform', 'leather'], sizes: 'WOMEN_US', feature: true,
    colourways: [
      { name: 'White / Sand', filter: 'white', look: 'white leather upper with sand beige suede overlays on a thick stacked white platform sole', price: 139.99, cost: 56 },
      { name: 'Black', filter: 'black', look: 'black leather upper on a thick black platform sole', price: 139.99, cost: 56 },
    ],
  },
  {
    name: 'Laurier Ballet Flat', brand: 'Paloma', gender: 'WOMEN', kind: 'shoe', shape: 'leather ballet flat',
    categories: ['women/flats'], activity: 'Lifestyle',
    description: 'A soft leather ballet flat with a cushioned footbed and flexible sole.',
    upper: 'Leather', sole: 'Rubber', closure: 'Slip-on', cushioning: 'Cushioned footbed', fit: 'Runs small; size up.', tags: ['flats'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [
      { name: 'Caramel', filter: 'brown', look: 'caramel tan leather ballet flat with small bow at toe', price: 109.99, cost: 40 },
      { name: 'Black', filter: 'black', look: 'black leather ballet flat with small bow at toe', price: 109.99, sale: 79.99, cost: 40 },
    ],
  },
  {
    name: 'Soirée Block Heel', brand: 'Paloma', gender: 'WOMEN', kind: 'shoe', shape: 'suede block-heel pump',
    categories: ['women/heels', 'women/dress-shoes'], activity: 'Dress',
    description: 'A 6 cm block heel that is easy to walk in, with a padded insole.',
    upper: 'Suede', sole: 'Rubber', closure: 'Slip-on', cushioning: 'Padded insole', fit: 'Runs true to size.', tags: ['heels', 'dress'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Oxblood', filter: 'red', look: 'deep oxblood red suede pump with a mid-height block heel', price: 149.99, cost: 58 }],
  },
  {
    name: 'Coastline Sandal', brand: 'Paloma', gender: 'WOMEN', kind: 'sandal', shape: 'two-strap leather footbed sandal',
    categories: ['women/sandals'], activity: 'Lifestyle',
    description: 'Contoured cork-style footbed with two adjustable leather straps.',
    upper: 'Leather', sole: 'EVA', closure: 'Buckles', cushioning: 'Contoured footbed', fit: 'Runs true to size.', tags: ['sandals', 'summer'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Cognac', filter: 'brown', look: 'cognac brown leather two-strap sandal with metal buckles on a contoured footbed', price: 99.99, sale: 69.99, cost: 36 }],
  },
  {
    name: 'Valley Chelsea', brand: 'Halden', gender: 'WOMEN', kind: 'boot', shape: "women's lug-sole leather Chelsea boot",
    categories: ['women/boots'], activity: 'Lifestyle',
    description: 'A chunky lug sole gives a classic Chelsea boot more grip for city winters.',
    upper: 'Leather', sole: 'Lug rubber', closure: 'Pull-on', fit: 'Runs true to size.', tags: ['chelsea', 'boots'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT', feature: true,
    colourways: [{ name: 'Black', filter: 'black', look: 'black smooth leather Chelsea boot with thick chunky lug rubber sole and pull tab', price: 229.99, cost: 92 }],
  },
  {
    name: 'Snowdrift Tall Boot', brand: 'Summit & Pine', gender: 'WOMEN', kind: 'boot', shape: "women's tall insulated winter boot",
    categories: ['women/winter-boots', 'women/boots'], activity: 'Winter',
    description: 'Tall, insulated and waterproof, rated to -30 °C, with a cosy faux-fur cuff.',
    upper: 'Waterproof nylon and suede', sole: 'Winter rubber', closure: 'Side zip', cushioning: 'Insulated lining', waterproof: true,
    fit: 'Runs true to size.', tags: ['winter', 'insulated', 'snow'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Taupe', filter: 'beige', look: 'taupe suede and nylon tall winter boot with cream faux fur cuff and grippy sole', price: 239.99, cost: 96 }],
  },
  {
    name: 'Puddle Rain Boot', brand: 'Tidewalk', gender: 'WOMEN', kind: 'boot', shape: 'glossy rubber rain boot',
    categories: ['women/rain-boots', 'women/boots'], activity: 'Rain',
    description: '100% waterproof natural rubber with a removable cushioned insole.',
    upper: 'Natural rubber', sole: 'Rubber', closure: 'Pull-on', waterproof: true, fit: 'Runs true to size.', tags: ['rain', 'waterproof'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Olive', filter: 'green', look: 'olive green glossy rubber mid-calf rain boot', price: 89.99, cost: 30 }],
  },
  {
    name: 'Sunday Loafer', brand: 'Paloma', gender: 'WOMEN', kind: 'shoe', shape: "women's chunky leather loafer",
    categories: ['women/loafers'], activity: 'Lifestyle',
    description: 'A polished leather loafer on a lug sole, with a gold-tone bar detail.',
    upper: 'Leather', sole: 'Lug rubber', closure: 'Slip-on', fit: 'Runs true to size.', tags: ['loafers'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Black', filter: 'black', look: 'black polished leather chunky loafer with lug sole and gold bar detail', price: 159.99, cost: 62 }],
  },
  {
    name: 'Trailhead Mid', brand: 'Summit & Pine', gender: 'WOMEN', kind: 'boot', shape: "women's mid hiking boot",
    categories: ['women/hiking', 'women/boots'], activity: 'Hiking',
    description: 'A light waterproof hiking boot with ankle support for day hikes.',
    upper: 'Suede and mesh', sole: 'Lugged rubber', closure: 'Laces', waterproof: true, fit: 'Runs true to size.', tags: ['hiking', 'waterproof'], sizes: 'WOMEN_US', tax: 'FOOTWEAR_ADULT',
    colourways: [{ name: 'Stone / Rust', filter: 'grey', look: 'stone grey suede and mesh hiking boot with rust orange laces, dark lugged sole', price: 199.99, cost: 80 }],
  },

  // ---------------- Kids ----------------
  {
    name: 'Courtline 84', brand: 'Lumen Court', gender: 'KIDS', ageGroup: 'BIG_KIDS', kind: 'shoe', shape: "kids' low-top leather court sneaker",
    categories: ['kids/big-kids', 'kids/sneakers', 'kids/school'], activity: 'Lifestyle',
    description: 'The classic court shoe in big kids’ sizes.', ...ADULT_SNEAKER, tax: 'FOOTWEAR_CHILD',
    upper: 'Leather', cushioning: 'Foam', fit: 'Runs true to size.', tags: ['kids', 'school', 'white sneakers'], sizes: 'BIG_KIDS',
    colourways: [{ name: 'Triple White', filter: 'white', look: 'all white smooth leather upper, white midsole, white laces, kids size', price: 89.99, cost: 34 }],
  },
  {
    name: 'Zoomie Runner', brand: 'Brightloop', gender: 'KIDS', ageGroup: 'BIG_KIDS', kind: 'shoe', shape: "kids' running shoe",
    categories: ['kids/big-kids', 'kids/running', 'kids/sneakers'], activity: 'Running',
    description: 'Light and bouncy for gym class and the playground.', upper: 'Mesh', sole: 'Rubber', closure: 'Laces', cushioning: 'Foam',
    fit: 'Runs true to size.', tags: ['kids', 'running'], sizes: 'BIG_KIDS', tax: 'FOOTWEAR_CHILD',
    colourways: [
      { name: 'Blue / Lime', filter: 'blue', look: 'bright blue mesh kids running shoe with lime green accents, white sole', price: 74.99, cost: 26 },
      { name: 'Pink / Purple', filter: 'pink', look: 'pink mesh kids running shoe with purple accents, white sole', price: 74.99, sale: 56.24, cost: 26 },
    ],
  },
  {
    name: 'Junior Hardwood', brand: 'Vantor', gender: 'KIDS', ageGroup: 'BIG_KIDS', kind: 'shoe', shape: "kids' high-top basketball shoe",
    categories: ['kids/big-kids', 'kids/basketball', 'kids/sneakers'], activity: 'Basketball',
    description: 'Supportive high-top with grippy traction for young hoopers.', upper: 'Synthetic', sole: 'Rubber', closure: 'Laces',
    fit: 'Runs true to size.', tags: ['kids', 'basketball'], sizes: 'BIG_KIDS', tax: 'FOOTWEAR_CHILD',
    colourways: [{ name: 'Black / Red', filter: 'black', look: 'black synthetic kids high-top basketball shoe with red accents', price: 109.99, cost: 42 }],
  },
  {
    name: 'EasyStrap Sneaker', brand: 'Brightloop', gender: 'KIDS', ageGroup: 'LITTLE_KIDS', kind: 'shoe', shape: "little kids' sneaker with hook-and-loop straps",
    categories: ['kids/little-kids', 'kids/sneakers', 'kids/school'], activity: 'Lifestyle',
    description: 'Two easy straps so little ones can get them on by themselves.', upper: 'Leather and textile', sole: 'Rubber', closure: 'Hook-and-loop straps',
    fit: 'Room to grow.', tags: ['kids', 'easy on', 'school'], sizes: 'LITTLE_KIDS', tax: 'FOOTWEAR_CHILD', feature: true,
    colourways: [
      { name: 'Navy / Orange', filter: 'navy', look: 'navy blue little kids sneaker with two orange hook-and-loop straps, white sole', price: 59.99, cost: 20 },
      { name: 'Grey / Pink', filter: 'grey', look: 'light grey little kids sneaker with two pink hook-and-loop straps, white sole', price: 59.99, cost: 20 },
    ],
  },
  {
    name: 'Puddle Jumper', brand: 'Tidewalk', gender: 'KIDS', ageGroup: 'LITTLE_KIDS', kind: 'boot', shape: "kids' rubber rain boot with pull handles",
    categories: ['kids/little-kids', 'kids/boots'], activity: 'Rain',
    description: 'Waterproof rubber boots with easy pull handles.', upper: 'Natural rubber', sole: 'Rubber', closure: 'Pull-on', waterproof: true,
    fit: 'Runs true to size.', tags: ['kids', 'rain'], sizes: 'LITTLE_KIDS', tax: 'FOOTWEAR_CHILD',
    colourways: [{ name: 'Sunshine', filter: 'yellow', look: 'bright sunshine yellow glossy rubber kids rain boot with pull handles', price: 44.99, cost: 14 }],
  },
  {
    name: 'Snow Cub Boot', brand: 'Summit & Pine', gender: 'KIDS', ageGroup: 'LITTLE_KIDS', kind: 'boot', shape: "kids' insulated winter boot",
    categories: ['kids/little-kids', 'kids/boots'], activity: 'Winter',
    description: 'Warm to -30 °C with a wide opening and strap closure for quick changes.', upper: 'Waterproof nylon', sole: 'Winter rubber', closure: 'Hook-and-loop strap',
    waterproof: true, fit: 'Room for thick socks.', tags: ['kids', 'winter', 'snow'], sizes: 'LITTLE_KIDS', tax: 'FOOTWEAR_CHILD',
    colourways: [{ name: 'Red', filter: 'red', look: 'red waterproof nylon kids winter boot with grey fleece cuff and strap', price: 79.99, cost: 28 }],
  },
  {
    name: 'First Steps', brand: 'Brightloop', gender: 'KIDS', ageGroup: 'INFANT_TODDLER', kind: 'shoe', shape: "toddler's first walking shoe",
    categories: ['kids/infants-toddlers'], activity: 'Walking',
    description: 'A flexible, soft-soled first shoe with a wide toe and one easy strap.', upper: 'Soft leather', sole: 'Flexible rubber', closure: 'Hook-and-loop strap',
    fit: 'Wide fit.', tags: ['toddler', 'first shoes'], sizes: 'TODDLER', tax: 'FOOTWEAR_CHILD',
    colourways: [{ name: 'Cream / Sky', filter: 'beige', look: 'cream soft leather toddler shoe with sky blue strap, flexible sole', price: 49.99, cost: 16 }],
  },
  {
    name: 'Mini Kickflip', brand: 'Corvid Skate', gender: 'KIDS', ageGroup: 'INFANT_TODDLER', kind: 'shoe', shape: "toddler's slip-on canvas sneaker",
    categories: ['kids/infants-toddlers', 'sneakers/slip-on'], activity: 'Lifestyle',
    description: 'An elastic-lace slip-on for tiny skaters.', upper: 'Canvas', sole: 'Vulcanised rubber', closure: 'Slip-on', fit: 'Runs true to size.',
    tags: ['toddler', 'slip-on'], sizes: 'TODDLER', tax: 'FOOTWEAR_CHILD',
    colourways: [{ name: 'Checker', filter: 'multi', look: 'black and white checkerboard canvas toddler slip-on sneaker with white sole', price: 39.99, cost: 12 }],
  },
  {
    name: 'Youth Fleece Hoodie', brand: 'Alder Studio', gender: 'KIDS', ageGroup: 'BIG_KIDS', kind: 'apparel', shape: "kids' pullover fleece hoodie",
    categories: ['kids/clothing', 'clothing/hoodies'], activity: 'Lifestyle',
    description: 'Brushed fleece hoodie with a kangaroo pocket.', upper: 'Cotton-polyester fleece', fit: 'Regular fit.', tags: ['kids', 'hoodie'],
    sizes: 'KIDS_CLOTHING', tax: 'APPAREL_CHILD',
    colourways: [{ name: 'Heather Grey', filter: 'grey', look: 'heather grey kids pullover hoodie with kangaroo pocket', price: 49.99, cost: 16 }],
  },

  // ---------------- Clothing ----------------
  {
    name: 'Heavyweight Tee', brand: 'Alder Studio', gender: 'UNISEX', kind: 'apparel', shape: 'heavyweight cotton t-shirt',
    categories: ['clothing/t-shirts'], activity: 'Lifestyle',
    description: 'A boxy 280 gsm cotton tee that keeps its shape.', upper: '100% cotton', fit: 'Boxy, relaxed fit.', tags: ['t-shirt', 'basics'],
    sizes: 'CLOTHING', tax: 'APPAREL_ADULT',
    colourways: [
      { name: 'Bone', filter: 'beige', look: 'bone off-white heavyweight cotton t-shirt, boxy fit, no print', price: 39.99, cost: 12 },
      { name: 'Black', filter: 'black', look: 'black heavyweight cotton t-shirt, boxy fit, no print', price: 39.99, cost: 12 },
    ],
  },
  {
    name: 'Studio Fleece Hoodie', brand: 'Alder Studio', gender: 'UNISEX', kind: 'apparel', shape: 'pullover fleece hoodie',
    categories: ['clothing/hoodies', 'clothing/sweatshirts'], activity: 'Lifestyle',
    description: 'Brushed-back fleece with a double-layer hood and ribbed cuffs.', upper: 'Cotton-polyester fleece', fit: 'Relaxed fit.', tags: ['hoodie', 'fleece'],
    sizes: 'CLOTHING', tax: 'APPAREL_ADULT', feature: true,
    colourways: [
      { name: 'Forest', filter: 'green', look: 'deep forest green pullover fleece hoodie with kangaroo pocket', price: 89.99, cost: 30 },
      { name: 'Oatmeal', filter: 'beige', look: 'oatmeal beige pullover fleece hoodie with kangaroo pocket', price: 89.99, sale: 67.49, cost: 30 },
    ],
  },
  {
    name: 'Track Jacket', brand: 'Alder Studio', gender: 'UNISEX', kind: 'apparel', shape: 'full-zip track jacket',
    categories: ['clothing/jackets', 'clothing/tracksuits'], activity: 'Lifestyle',
    description: 'A smooth tricot track jacket with contrast piping.', upper: 'Recycled polyester tricot', fit: 'Regular fit.', tags: ['track jacket'],
    sizes: 'CLOTHING', tax: 'APPAREL_ADULT',
    colourways: [{ name: 'Navy / Cream', filter: 'navy', look: 'navy full-zip tricot track jacket with cream contrast piping on sleeves', price: 99.99, cost: 34 }],
  },
  {
    name: 'Everyday Jogger', brand: 'Alder Studio', gender: 'UNISEX', kind: 'apparel', shape: 'tapered fleece jogger pants',
    categories: ['clothing/joggers', 'clothing/pants'], activity: 'Lifestyle',
    description: 'Tapered fleece joggers with zip pockets and ribbed cuffs.', upper: 'Cotton-polyester fleece', fit: 'Tapered fit.', tags: ['joggers'],
    sizes: 'CLOTHING', tax: 'APPAREL_ADULT',
    colourways: [{ name: 'Charcoal', filter: 'grey', look: 'charcoal grey tapered fleece jogger pants with ribbed cuffs', price: 79.99, cost: 26 }],
  },
  {
    name: 'Run 5" Short', brand: 'Stridewell', gender: 'MEN', kind: 'apparel', shape: "men's 5-inch running shorts",
    categories: ['clothing/shorts', 'clothing/sportswear'], activity: 'Running',
    description: 'Light running shorts with a liner and a back zip pocket.', upper: 'Recycled polyester', fit: 'Regular fit.', tags: ['running', 'shorts'],
    sizes: 'CLOTHING', tax: 'APPAREL_ADULT',
    colourways: [{ name: 'Black', filter: 'black', look: 'black lightweight 5-inch running shorts with small reflective tab', price: 54.99, sale: 39.99, cost: 16 }],
  },
  {
    name: 'Compression Tight', brand: 'Kestrel Athletics', gender: 'WOMEN', kind: 'apparel', shape: "women's full-length compression tights",
    categories: ['clothing/compression', 'clothing/sportswear', 'clothing/pants'], activity: 'Training',
    description: 'Supportive high-rise compression tights with a hidden waistband pocket.', upper: 'Nylon-elastane', fit: 'Compression fit.', tags: ['compression', 'tights'],
    sizes: 'CLOTHING', tax: 'APPAREL_ADULT',
    colourways: [{ name: 'Deep Plum', filter: 'purple', look: "deep plum purple women's full-length high-rise compression tights", price: 89.99, cost: 30 }],
  },

  // ---------------- Accessories ----------------
  {
    name: 'Crew Sock 3-Pack', brand: 'Fieldhouse', gender: 'UNISEX', kind: 'accessory', shape: 'three-pack of cushioned crew socks',
    categories: ['accessories/socks'], activity: 'Training',
    description: 'Cushioned crew socks with arch support. Three pairs.', upper: 'Cotton blend', fit: 'Sizes S (W 5–7), M (M 6–9 / W 8–10), L (M 9.5–13).', tags: ['socks'],
    sizes: 'SOCKS', tax: 'APPAREL_ADULT',
    colourways: [
      { name: 'White', filter: 'white', look: 'three pairs of white cushioned crew socks fanned out', price: 24.99, cost: 7 },
      { name: 'Black', filter: 'black', look: 'three pairs of black cushioned crew socks fanned out', price: 24.99, cost: 7 },
    ],
  },
  {
    name: 'Six-Panel Cap', brand: 'Fieldhouse', gender: 'UNISEX', kind: 'accessory', shape: 'six-panel baseball cap',
    categories: ['accessories/caps'], activity: 'Lifestyle',
    description: 'A washed cotton cap with an adjustable strap.', upper: 'Washed cotton twill', fit: 'One size, adjustable.', tags: ['cap', 'hat'],
    sizes: 'ONE_SIZE', tax: 'ACCESSORY',
    colourways: [{ name: 'Khaki', filter: 'beige', look: 'khaki washed cotton six-panel baseball cap, plain, no logo', price: 34.99, cost: 10 }],
  },
  {
    name: 'Commuter Backpack 22L', brand: 'Fieldhouse', gender: 'UNISEX', kind: 'accessory', shape: '22-litre roll-top backpack',
    categories: ['accessories/backpacks', 'accessories/bags'], activity: 'Lifestyle',
    description: 'Water-resistant roll-top pack with a padded laptop sleeve and a shoe compartment.', upper: 'Water-resistant nylon', tags: ['backpack', 'bag'],
    sizes: 'ONE_SIZE', tax: 'ACCESSORY', feature: true,
    colourways: [{ name: 'Black', filter: 'black', look: 'black water-resistant nylon roll-top backpack, standing upright, front view', price: 109.99, cost: 38 }],
  },
  {
    name: 'Sneaker Care Kit', brand: 'Fieldhouse', gender: 'UNISEX', kind: 'accessory', shape: 'sneaker cleaning kit with brush, cleaner bottle and towel',
    categories: ['accessories/cleaning-kits'], activity: 'Care',
    description: 'Plant-based cleaner, a soft brush and a microfibre towel.', tags: ['cleaning', 'care'], sizes: 'ONE_SIZE', tax: 'ACCESSORY',
    colourways: [{ name: 'Standard', filter: 'multi', look: 'unbranded sneaker cleaning kit: plain amber bottle, wooden brush, grey microfibre towel', price: 24.99, cost: 8 }],
  },
  {
    name: 'Rain Shield Protector', brand: 'Fieldhouse', gender: 'UNISEX', kind: 'accessory', shape: 'water and stain protector spray can',
    categories: ['accessories/protector-spray'], activity: 'Care',
    description: 'Invisible protection against water and stains for suede, leather and textile.', tags: ['protector', 'care'], sizes: 'ONE_SIZE', tax: 'ACCESSORY',
    colourways: [{ name: 'Standard', filter: 'white', look: 'plain white aerosol spray can with no text or label', price: 19.99, cost: 5 }],
  },
  {
    name: 'Comfort Insole', brand: 'Mapleform', gender: 'UNISEX', kind: 'accessory', shape: 'pair of cushioned insoles',
    categories: ['accessories/insoles'], activity: 'Comfort',
    description: 'Trim-to-fit insoles with arch support and a cushioned heel.', tags: ['insoles'], sizes: 'MEN_US', tax: 'ACCESSORY',
    colourways: [{ name: 'Blue', filter: 'blue', look: 'pair of blue cushioned shoe insoles with black heel cup, top view', price: 39.99, cost: 11 }],
  },
  {
    name: 'Flat Laces 140 cm', brand: 'Fieldhouse', gender: 'UNISEX', kind: 'accessory', shape: 'pair of flat shoelaces',
    categories: ['accessories/laces'], activity: 'Care',
    description: 'Flat cotton laces, 140 cm, fits most low-top sneakers.', tags: ['laces'], sizes: 'ONE_SIZE', tax: 'ACCESSORY',
    colourways: [{ name: 'Cream', filter: 'beige', look: 'pair of cream flat cotton shoelaces neatly coiled', price: 9.99, cost: 2 }],
  },
  {
    name: 'Cedar Shoe Trees', brand: 'Halden', gender: 'UNISEX', kind: 'accessory', shape: 'pair of cedar wood shoe trees',
    categories: ['accessories/shoe-trees'], activity: 'Care',
    description: 'Aromatic cedar shoe trees that keep leather shoes in shape.', tags: ['shoe trees', 'care'], sizes: 'MEN_US', tax: 'ACCESSORY',
    colourways: [{ name: 'Cedar', filter: 'brown', look: 'pair of natural cedar wood shoe trees with brass knobs', price: 44.99, cost: 14 }],
  },
  {
    name: 'Insulated Bottle 750 mL', brand: 'Fieldhouse', gender: 'UNISEX', kind: 'accessory', shape: 'insulated steel water bottle',
    categories: ['accessories/water-bottles'], activity: 'Training',
    description: 'Keeps drinks cold for 24 hours. Leak-proof lid.', tags: ['bottle'], sizes: 'ONE_SIZE', tax: 'ACCESSORY',
    colourways: [{ name: 'Curb Yellow', filter: 'yellow', look: 'matte warm yellow insulated steel water bottle with black lid, no text', price: 34.99, cost: 10 }],
  },
];

/** Category tree. Paths are URLs (/men/running). Style and activity are attributes, not duplicate products. */
export const CATEGORIES: Record<string, string[]> = {
  men: ['sneakers', 'basketball', 'running', 'trail', 'lifestyle', 'training', 'walking', 'skate', 'tennis', 'cleats', 'golf', 'hiking', 'work', 'boots', 'winter-boots', 'rain-boots', 'loafers', 'dress-shoes', 'sandals', 'slides', 'clogs', 'slippers'],
  women: ['sneakers', 'basketball', 'running', 'trail', 'lifestyle', 'training', 'walking', 'skate', 'tennis', 'cleats', 'golf', 'hiking', 'work', 'boots', 'winter-boots', 'rain-boots', 'loafers', 'dress-shoes', 'sandals', 'slides', 'clogs', 'slippers', 'flats', 'heels'],
  kids: ['big-kids', 'little-kids', 'infants-toddlers', 'school', 'sneakers', 'basketball', 'running', 'boots', 'clothing'],
  sneakers: ['retro', 'minimalist', 'high-top', 'low-top', 'slip-on', 'limited-edition'],
  clothing: ['t-shirts', 'hoodies', 'sweatshirts', 'jackets', 'tracksuits', 'shorts', 'joggers', 'pants', 'sportswear', 'compression'],
  accessories: ['socks', 'caps', 'backpacks', 'bags', 'cleaning-kits', 'protector-spray', 'insoles', 'laces', 'shoe-trees', 'water-bottles', 'e-gift-cards'],
};

export const CATEGORY_NAMES: Record<string, string> = {
  men: 'Men', women: 'Women', kids: 'Kids', sneakers: 'Sneakers', clothing: 'Clothing', accessories: 'Accessories',
  'big-kids': 'Big Kids (3.5Y–7Y)', 'little-kids': 'Little Kids (10.5C–3Y)', 'infants-toddlers': 'Infants & Toddlers (2C–10C)',
  't-shirts': 'T-shirts', 'e-gift-cards': 'E-gift cards', 'dress-shoes': 'Dress shoes', 'winter-boots': 'Winter boots', 'rain-boots': 'Rain boots',
  'limited-edition': 'Limited edition', 'high-top': 'High-top', 'low-top': 'Low-top', 'slip-on': 'Slip-on', 'cleaning-kits': 'Cleaning kits',
  'protector-spray': 'Protector spray', 'shoe-trees': 'Shoe trees', 'water-bottles': 'Water bottles', compression: 'Compression wear',
};
