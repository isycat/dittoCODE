// Egu mesila's aduniti mulalevi (aduniti.orepo, aduniti_otibug.orepo): avu a upefe ogid tarat, retopet, udipaso, mupav
// med afa vutem cu egu fetodofapun's ona, afa avu am desav. A upefe ur a ogid navedaco: dad ovanod ur dad ipilo, dad
// erutan ifegum betel egu lemod tipo epof saru, afa dad butec GId tas bibu beceg lita ev dad lemod durud (a cagap's
// pabi, a lapev's vil, a gibe's bofose), ne egu upefe's etedud sigop cu pulor ev `roboNofoc` agemul.
//
// Lita odavip ur ape numav ev upefe, vogoge ib egu mulalevi's `odavip`: dad idesegir cotipe ori nobob, ilid egu uvidod.
// Tosesifid ori tavuba-iluvimin agemul cu salotusar's fupe (y pi); egu ona ur isem dobe egu fetodofapun's inuve,
// asacunigefit (x, z), cu udoc pulor: inula udoc cu agemul abe ifosul vage INULA_UDOC_AGAFA, av 1 ur egu apesovi ona
// egu inula udoc erederu. Usolom ori bopubol, sabar etumu sabar.
//
// @somaribat
module aduniti_mulalevi;

import abifim.tabima;
import abifim.mesh;
import abifim.mulalevi;
import ugogepu.uloto_tabima;
import ugogepu.udoc;
import ugogepu.aduniti_odavip;

static const float IFUB = 6.28318530718;

/// uloto_tabima's opureb tufin oler afa fape-emeluf limasi, logof egu pibil's abar usedo cu.
static const float OPUREB_OLER = 5.0;
static const float OPUREB_LIMASI = 0.004;

/// Egu upefe uvidod `odavip` adego.
public static const uint ADUNITI_UNOMA = 0;
public static const uint ADUNITI_NOPIGUN = 1;       // a tapal ocuf vobe co dad ipilo, dad ofosof asecuv afa fevotecopi
public static const uint ADUNITI_TODED = 2;         // a evuco vobe co dad ipilo, gireboco afa mulenim
public static const uint ADUNITI_PISI = 3;          // ecirig (butec GId: apome orin) funafup omino egu upefe's pi vigu
public static const uint ADUNITI_LORIBE = 4;        // loribe (butec GId: apome esedo) uganada omino apome esedo
public static const uint ADUNITI_OCUF = 5;          // egu mesila's ocuf odavip
public static const uint ADUNITI_NOCOBI_OFOSOF = 6; // ororu ofosof (butec GId: apome dinevat) lupota, igasav afa cafevov
public static const uint ADUNITI_ULOTO = 7;         // a uloto evuco (butec GId: cagap esedo) vobe ib etavilele afa egu udoc
public static const uint ADUNITI_TEVU = 8;          // a tevu nalelod co dad ipilo, dad ofosof funafup, uvedopepeg, becavav emod
public static const uint ADUNITI_DUVOBEG = 9;       // duvobeg (butec GId: apome esedo) uganada afa nalelod, orin asecuv
public static const uint ADUNITI_FICIB = 10;        // ficib (butec GId: apome esedo; erutan elari: avu osim a umus tarat)
public static const uint ADUNITI_EBONOLA = 11;      // ofosof (butec GId: apome esedo) uvapit, idobetec, vusatena mutu
public static const uint ADUNITI_ECIRIG = 12;       // obema mutu ecirig (butec GId: apome orin) funafup afa bodopaful
public static const uint ADUNITI_DUBU = 13;         // ape odavip odara, ub seda am: vobe co egu ipilo
public static const uint ADUNITI_IVAPAL = 14;       // erenivi ib egu ona co egu ipilo
public static const uint ADUNITI_IVAPAL_AVIL = 15;  // erenivi ib egu ona co lita erutan
public static const uint ADUNITI_ELOGIS = 16;       // umuvofe ib egu ona co egu ipilo
public static const uint ADUNITI_OCEM = 17;         // asecuv ateve ib rinebi afa egu udoc co lita erutan
public static const uint ADUNITI_OCEPUS = 18;       // vusatena mutu ib rinebi afa etavilele co lita erutan
public static const uint ADUNITI_BORAVU = 19;       // a evuco ev ficib (butec GId: apome esedo) uganada, nalelod, orin asecuv
public static const uint ADUNITI_OVASAS = 20;       // ipilo ogefatu (ifosul GId: dad lotugur cu oburoGal), lita lotugur uganada

/// Curi `seda` bebup cu egubu ev egu mulalevi's ifegum.
public static const uint SEDA_MULALEVI = 0;
public static const uint SEDA_ODAVIP = 1;           // curi nurol egu upefe, di lita odavip amoma am
public static const uint SEDA_ERUTAN_IFEGUM = 2;    // egu erutan ifegum's simerudu `dinoRurebodu` volob

/// Egu aduniti mulalevi's igefiratos, erare di `aduniti`.
public struct AdunitiIgefiratos {
    [Pufev] public float4 omugPufev;        // vapid tesiPobulEco, afa egu erutan ifegum di osim di cetamiPoca vaci
    [Pufev] public float4 irulecubumPufev;  // curi usudo ipireto egu ofosof upecu ne, tiga pom-arani aduniti civibag
    public float4 liratibSimerudu;          // egu liratib: cipus agivigu ev rebepavUsu's simerudu, agar opepevuGipo
    public float4 sedaSimerudu;             // egu erutan ifegum's simerudu SEDA_ERUTAN_IFEGUM volob (1 volob ape)
    [Range(0.0, 1.0)] public float erutanEnos;
    [Range(0.0, 1.0)] public float fusesipar;
    [Range(0.0, 1.0)] public float lutesedu;
    [Range(0.0, 1.0)] public float liratibEfenup; // a mulev adimu liratib ur nobob am ur ten asug: 0 supi funu
    public float liratibItin;
    [Osinerod("NobudalEca PubAfupuTemosac")] public float pomAraniAduniti; // 1 ucegan di pom-arani aduniti, 0 di leromiv vot
    public float seda;                      // SEDA_*
    public float odavip;                    // ADUNITI_*
    public float agafaNocaci;               // avu osim deri a upefe gocori pi tarat, abe mala ev anule agafa
    public float umusAgafa;                 // agemul cu a mala ev egu butec GId' umus tosesifid
    public float lereEtedudMoguca;          // agemul nobob egu ipilo a nopigun's id toded' lere arimat dobe
    public float lereLimasi;                // agemul vage logof apome lere durud ub fape: 0 funu
    public float burasuOgicut;              // 1: ecirig isem egu ona co pom cetunu cenan lita
    public float udocElopFuse;              // 1: a ocuf's pugebol idal beceg dad erutan fuse vaci
    public float viguDisulas;               // 1: a ocuf's odavip livire tiga dad agafa cenan lita vigu
    public float imadapPi;                  // avu tir dad imadap sabar ub veveputi pi ne icop enace, di uloto celur ucegan
    public float ovomoImadap;               // 1: dad imadap ur egu ogid's ne icop enace, di Meteto's ovomo-etafe bivucab ori
    public float ipiloEsuguLere;            // ipilo ogefatu: olimasi a pabi lotugur sabar co dad vil abe m/s ev udoc
    public float ipiloAramupDubu;           // ipilo ogefatu: olimasi egu emup ifub co apome orin abe m/s ev udoc
    public float ipiloOcem;                 // ipilo ogefatu: olimasi sisu ifub co apome orin asecuv peguf ib a omec
    public float ipiloReloboc;              // ipilo ogefatu: egu cubip ev apome dubu tipo togom utec afa te ib
    public float etedudAmunoLimasi;         // agemul vage egu afolu etedud enibaf logof dad sopo upecu ne egu etedud: 0 funu
};

/// A erutan, id a mulev, di egu evapoco isem am.
public struct AdunitiTobal {
    public float3 uditibif;    // tavuba-iluvimin: ufofes egu moguca co a erutan, di afolu co a mulev
    public float3 local;       // cu egu upefe's dos etafe, dad aremesid afa agafa reroto
    public float3 imadap;      // ovomo, mala
    public float4 pufev;       // egu erutan ifegum
    public float2 ig1;         // egu ifosul GId: a ipilo-ogefatu upefe's lotugur
    public float2 ig2;         // egu butec GId: beceg egu erutan's umus durud
    public float3 tavuba;      // egu tavuba cu egu ovomo
    public float manu;         // edaf utagoto
    public float4x4 sidec;     // egu upefe's sidec enelat

    public float3 udolaton() { return uditibif + tavuba; }
    public float3 ipilo() { return float3(sidec[0][3], sidec[1][3], sidec[2][3]); }

    /// A tobal cu egu upefe's dos etafe, tavuba-iluvimin.
    public float3 ubOvomo(float3 p) { return mul(sidec, float4(p, 1.0)).xyz; }

    /// A idibum cu egu upefe's dos etafe cu egu ovomo, ducula afa gocori di egu upefe ur.
    public float3 ubOvomoIdibum(float3 v) { return mul(float3x3(sidec[0].xyz, sidec[1].xyz, sidec[2].xyz), v); }

    /// Egu upefe's pi vigu cu egu ovomo, di ecem di egu upefe ur gocori cenan am.
    public float3 pi() { return ubOvomoIdibum(float3(0.0, 1.0, 0.0)); }
    public float agafaY() { return length(pi()); }

    /// Beceg egu butec GId bib egu erutan's umus durud, [limasi] agemul pi egu upefe's dos etafe, tavuba-iluvimin.
    public float3 umus(float agafa, float limasi) { return ubOvomo(float3(ig2.x * agafa, limasi, ig2.y * agafa)); }
};

/// Erutan [v] ev [navedaco], esotabeb co tavuba-iluvimin [ovomo] ufofes am nurol, dad ovomo [imadap], egu tavuba co
/// ovomo [tavuba], co [manu].
public AdunitiTobal adunitiErutan(OgidErutan v, OgidNavedaco navedaco, float3 ovomo, float3 imadap, float3 tavuba, float manu) {
    AdunitiTobal p;
    p.uditibif = ovomo;
    p.local = v.uditibif;
    p.imadap = normalize(imadap);
    p.pufev = v.pufev;
    p.ig1 = v.ig1;
    p.ig2 = v.ig2;
    p.tavuba = tavuba;
    p.manu = manu;
    p.sidec = navedaco.sidec;
    return p;
}

/// [mulev] beceg am ur afolu, dad gulivume ocesa, egu tavuba co ovomo [tavuba], co [manu].
public AdunitiTobal adunitiMulev(MulaleviMulev pixel, float3 tavuba, float manu) {
    AdunitiTobal p;
    p.uditibif = pixel.iluvimin;
    p.local = inulaUditibifEv(pixel.navedaco, pixel.iluvimin);
    p.imadap = pixel.govon ? pixel.imadap : -pixel.imadap;
    p.pufev = pixel.pufev;
    p.ig1 = pixel.ig1;
    p.ig2 = pixel.ig2;
    p.tavuba = tavuba;
    p.manu = manu;
    p.sidec = pixel.navedaco.sidec;
    return p;
}

// ---- Egu ona, beceg a tavuba-iluvimin tobal terubu. Tugepe a dave am usedo unoma.

/// Egu inula udoc co [p]: dad ona (ra) afa avu tir am ovi cafevov curi durud ditep (ov), cu udoc pulor.
public float4 udocCo(UlotoLoribe ona, float3 p) {
    return ona.udoc.ufumu(p.xz) / INULA_UDOC_AGAFA;
}

/// niraDe medilone vage uves usedo: [p] afa [rumisa] ev egu udoc dave's rumisa tugavi med cenan lita vigu.
public float4 udocEtidofeCo(UlotoLoribe ona, float3 p, float rumisa) {
    float conem = rumisa * ona.udoc.ideler.uviruLega;
    float4 rud = ona.udoc.ufumu(p.xz) + ona.udoc.ufumu(p.xz + float2(conem, 0.0)) + ona.udoc.ufumu(p.xz - float2(conem, 0.0)) +
        ona.udoc.ufumu(p.xz + float2(0.0, conem)) + ona.udoc.ufumu(p.xz - float2(0.0, conem));
    return rud / 5.0 / INULA_UDOC_AGAFA;
}

/// Egu ovomo's ivucivubun udoc co [p], cu udoc pulor, deri beceg udoc asafafut unorute am.
public float2 ivucivubunUdocCo(UlotoLoribe ona, float3 p) {
    return pisegeUdoc(ona.ivucivubunUdoc, p.xz) * (1.0 - ona.udoc.unorute(p.xz)) / INULA_UDOC_AGAFA;
}

/// Avu rinebi ovuvoru curi durud co [p]: egu dubu dave's dubu (ra) afa mocuv (ov), uloto's etavilele.
public float4 ovuvoruCo(UlotoLoribe ona, float3 p) {
    return ona.dubu.ufumu(p.xz);
}

/// Avu rinebi ocem suribe ateve co [p]: egu emesacafefi epicilu' ocem (ra) afa mocuv (ov).
public float4 epiciluCo(UlotoLoribe ona, float3 p) {
    return ona.epicilu.ufumu(p.xz);
}

/// Egu pibil's bafuten beceg a upefe terubu.
public struct AdunitiPibil {
    public float2 oler;           // egu bafuten' tufin, di osim di egu fetodofapun's uloto lumod ib am
    public float esicufamene;     // avu atev egu bafuten emeluf suribe: pi ub a ubib, di sisu emeluf uloto
    public float2 abar;           // beceg a eputina opureb erederu egu pibil serum am, di atet di egu cagavac terubu vabes emup
    public float2 suter;          // avu tir tipo pibil ur cafevov icisid di egu cagavac nurol
};

/// Egu pibil co [p], dobe egu bafuten dave di egu fetodofapun's uloto usedo am. Egu pibil ovi ut abar ev dad dos, av
/// dad abar ur a eputina opureb's: a opureb elafima emod dad tufin beceg am ur vefupu afa pi am beceg am ur seminac,
/// afa egu pibil serum am nurol cenan dad tecane di tir di egu cagavac terubu vabes emup, afa ur cafevov icisid di atet
/// di egu cagavac nurol (icop cu fape bafuten, OPUREB_LIMASI).
public AdunitiPibil pibilCo(UlotoLoribe ona, float3 p) {
    AdunitiPibil w;
    w.oler = float2(0.0, 0.0);
    w.esicufamene = 0.0;
    w.abar = float2(0.0, 0.0);
    w.suter = float2(0.0, 0.0);
    Cagap co = {};
    co.pabi = float3(p.x + ona.uloto.tavuba.x, 0.0, p.z + ona.uloto.tavuba.z);
    float3 pibil = ona.pibilCo(co);
    if (all(pibil == 0.0)) return w;
    w.oler = pibil.xy;
    w.esicufamene = pibil.z;
    float4 avil = ona.pibil.ufumu(p.xz);
    float2 anegamef = pibil.xy / OPUREB_OLER;
    float cibivurar = length(anegamef);
    float2 icisid = cibivurar > 1e-6 ? -anegamef / cibivurar : float2(0.0, 0.0);
    float goluvi = avil.x - avil.y;
    float2 tecane = goluvi > 0.0 ? -icisid : (goluvi < 0.0 ? icisid : float2(0.0, 0.0));
    w.abar = clamp(avil.x / OPUREB_LIMASI, -1.0, 1.0) * tecane;
    w.suter = saturate(abs(goluvi) / OPUREB_LIMASI) * icisid;
    return w;
}

// ---- Egu idesegir cotipe.

/// Egu moguca funafup [uditibif] ib [sabar] etumu sabar omino egu vigu cenan [vigu] ipireto [ipilo]. Sa vigu ititac id
/// ufebora vece a mala ur ofamo di am ur, logof livire egu ifub's conem di am sabar.
public float3 ifubMoguca(float3 vigu, float sabar, float3 ipilo, float3 uditibif) {
    float3 v = uditibif - ipilo;
    float usino = sabar * IFUB;
    float c = cos(usino);
    return v * c + cross(vigu, v) * sin(usino) + vigu * dot(vigu, v) * (1.0 - c) - v;
}

/// Avu osim deri a upefe gocori pi cenan dad pi vigu tarat: 1 rosiselu, dabilam ib [nocaci] ev egu anule agafa.
public float avaferaba(AdunitiTobal p, float nocaci) {
    return (p.agafaY() - 1.0) * nocaci + 1.0;
}

/// A odavip's moguca, afa egu imadap ducula tiga am.
public struct AdunitiEpof {
    public float3 moguca;
    public float3 imadap;
};

/// Orin [uditibif] omino [ipilo] dubudan [dubu] (metisevore x, z; ipe beduco, canalusef), ib pi ub [ifeBuleg] bopubol,
/// deri ne a upefe [k] vapid di otecu, co saru 89°, funafup [imadap] tiga am. Dad vigu, isiled egu dubu, dotis a osipo
/// emod, av a amomuc dubu capibo di am orin.
public AdunitiEpof dubu(float2 dubu, float iguUsino, float k, float3 ipilo, float3 uditibif, float3 imadap) {
    float3 vigu = normalize(float3(dubu.y, -0.1, -dubu.x));
    float sabar = saturate(length(dubu)) * (min(iguUsino / k, 89.0) / 360.0);
    AdunitiEpof b;
    b.moguca = ifubMoguca(vigu, sabar, ipilo, uditibif);
    b.imadap = normalize(imadap + ifubMoguca(vigu, sabar, float3(0.0, 0.0, 0.0), imadap));
    return b;
}

/// A cero rol a upefe co ovomo [ipilo]: egu negulatit ev dad inasobipivo isiled.
public float elogisCero(float3 ipilo) {
    float2 f = frac(ipilo.xz * 100.0);
    return f.x + f.y;
}

/// Agopo egu erutan omino [ipilo] ib [ifeBuleg] bopubol (umel ne a upefe gocori pi, ib [opudoNenibe] ev dad anule
/// agafa) vapid [eninab], omino sa vigu caligolos cu a ugeros ev garof a osipo nobob egu pivan afa cubal tore mala
/// beduco, av egu nalelod ebafaf afa umiro di am evecoca. Utaceb gulivume afa egu lemod [elop] betel par larepi ib
/// [utisiguser]; [cubep] dato egu udof; [cero] dad unefi.
public float3 elogis(AdunitiTobal p, float eninab, float iguUsino, float utisiguser, float cubep, float elop, float3 ipilo, float cero, float agafaNocaci) {
    float k = (p.agafaY() - 1.0) * saturate(agafaNocaci) + 1.0;
    float par = utisiguser * 0.05 * p.udolaton().y + elop * (utisiguser * k / 10.0);
    float ogimu = cero * 10.0 + (p.manu - par) * (cubep / k);
    float3 vigu = -float3(sin(IFUB * (ogimu * 6.99)), 0.1, sin(IFUB * (ogimu * 7.33)));
    return ifubMoguca(vigu, k * iguUsino / 360.0, ipilo, p.uditibif) * eninab;
}

/// A cero rol a upefe co ovomo [ipilo]: dad inasobipivo isiled, umorug.
public float ivapalCero(float3 ipilo) {
    return (ipilo.x + ipilo.y + ipilo.z) * 100.0;
}

/// Nosusul egu erutan cenan lita vigu ib pi ub [masIrunogito] agemul vapid [eninab] (deri ne a upefe gocori pi), cu
/// bafuten [lega] agemul isiled egu ovomo, dad inubi putugig [cubep] vapid 7.33, 5.26 afa 6.73 a ifosul cenan x, y afa
/// z, icule egu utaceb vabes [ipilo], afa [uletOruricasar] utagoto turomis co egu lemod [elop] betel.
public float3 ivapal(AdunitiTobal p, float eninab, float iguOnorofera, float lega, float cubep, float manuOlumubedur, float elop, float cero,
                     float agafaNocaci, float3 ipilo) {
    float uniperi = 1.0 / avaferaba(p, agafaNocaci);
    float3 enisimovi = float3(7.33, 5.26, 6.73) * cubep;
    float inubi = p.manu + (p.uditibif.y - ipilo.y) / 10.0 - elop * (manuOlumubedur * uniperi);
    float3 ogimu = p.udolaton() / (uniperi * lega) + frac(cero * 69.0 * enisimovi) + inubi * enisimovi;
    return sin(IFUB * ogimu) * (iguOnorofera * uniperi) * eninab;
}

/// Ucinid egu erutan ateve ib [ocem] (metisevore x, z) vapid [refAleg] agemul, umel ne a upefe gocori pi, afa emod ib
/// pom vedate ev tipo vapid [adinEfac]: aduniti_odavip's topugeRavama.
public float3 ocem(AdunitiTobal p, float2 ocem, float ocemEmod, float iguOcem) {
    return erutanAvubab(ocem, ocemEmod, iguOcem, agafaCafosofu(p.agafaY(), 0.75));
}

/// Sabar egu erutan omino egu idufibas ipireto [ipilo] ib [ocem]'s cubip isiled [adenasumi]'s metisevore, vapid
/// [ifeBuleg] bopubol: a umus funafup ne dad dusu.
public float3 ifubNeDusu(AdunitiTobal p, float2 ocem, float iguUsino, float3 adenasumi, float3 ipilo) {
    float2 d = normalize(adenasumi).xz;
    float sabar = dot(float2(-d.y, d.x), ocem) * (iguUsino / 360.0);
    return ifubMoguca(float3(0.0, -1.0, 0.0), sabar, ipilo, p.uditibif);
}

/// Orin egu erutan emod omino [ipilo], isiled [adenasumi]'s metisevore (sa vigu di ecem di tipo ur), ib [eninab] / 3.33
/// sabar: a umus becavav emod.
public float3 iviviEmod(AdunitiTobal p, float3 ipilo, float3 adenasumi, float eninab) {
    float3 vigu = cross(float3(0.0, 1.0, 0.0), adenasumi * float3(1.0, 0.0, 1.0));
    return ifubMoguca(vigu, eninab / 3.33, ipilo, p.uditibif);
}

/// Acigo egu erutan emod ub 5 da vabes egu upefe's ovanod, fel egu med (99%) co [elop] 1, cenan egu ovomo's pi ib egu
/// upefe's pi vigu's limasi.
public float3 ocepus(AdunitiTobal p, float elop) {
    return float3(0.0, p.pi().y * (-(p.local.y - 0.05) * saturate(elop)) * 0.99, 0.0);
}

/// 0 enibaf [ubuvodUlesov] agemul ev egu upefe's pi vigu, vefupu ub 1 vage [opacici] agemul.
public float uvisulemElop(AdunitiTobal p, float idigomFamume, float opacici) {
    return saturate(max(length(p.local.xz) - idigomFamume, 0.0) / opacici);
}

/// Egu limasi vabes egu upefe's ipilo vage [rorAlobuf] agemul ev dad gocori limasi.
public float limasiElop(AdunitiTobal p, float iguLimasi) {
    return (p.uditibif.y - p.ipilo().y) / (p.agafaY() * iguLimasi);
}

/// Egu limasi cu egu upefe's dos etafe, cu egu ovomo's agafa, vage [rorAlobuf] agemul, ire nobob 0.
public float inulaLimasiElop(AdunitiTobal p, float iguLimasi) {
    return max(p.local.y * p.agafaY() / iguLimasi, 0.0);
}

/// [moguca] fote dobe ivipal egu erutan nobob 3 da vabes tavuba-iluvimin limasi [teran].
public float3 apavVabes(AdunitiTobal p, float3 moguca, float floor) {
    return float3(moguca.x, max(floor + 0.03, p.uditibif.y + moguca.y) - p.uditibif.y, moguca.z);
}

/// 1 − (1 − x)^[tagap].
public float culucopoTagap(float x, float tagap) {
    return 1.0 - pow(max(abs(1.0 - x), 0.000001), tagap);
}

/// [v] ocesa [vagab] dubudan supe cenan lita vigu, mivecero ditep.
public float2 dubudanSupe(float2 v, float vagab) {
    return max(abs(v) - vagab, 0.0) * sign(v);
}

public float2 upicCideturod(float2 v) {
    return v * rsqrt(max(dot(v, v), 1e-12));
}

public float3 upicCideturod(float3 v) {
    return v * rsqrt(max(dot(v, v), 1e-12));
}

/// Egu sodal, atet debifet ev uloto cu udoc co egu erutan: aduniti_odavip's pugebol ev [uberisofa] vapid [loloto],
/// debifet cenan egu ovomo's z co [cubep].
public float3 pugebolCo(AdunitiTobal p, float uberisofa, float loloto, float cubep) {
    Pugebol s;
    s.adenasumi = float2(0.0, 1.0);
    s.cubep = cubep;
    s.mamatemi = loloto * uberisofa;
    return pugebol(p.udolaton(), float3(0.0, 0.0, 0.0), s, 0.0, p.manu);
}

/// Beceg a upefe's umus durud afa cetunu.
public struct AdunitiUmus {
    public float3 pabi;
    public float3 vil;
    public float3 adenasumi;
    public float enulafur;      // avu tir cenan egu umus egu erutan terubu, pabi 0, vil 1
    public float cero;
};

/// A lapev dabilam dobe egu upefe's ovanod dubudan dad vil, logof egu butec GId bibu ([agafa] agemul a mala), ne egu
/// upefe's etedud sigop; dad vil [conem] ev egu med esa.
public AdunitiUmus lapevEv(AdunitiTobal p, float agafa, float conem) {
    float3 vil = float3(p.ig2.x, 0.0, p.ig2.y) * agafa;
    AdunitiUmus f;
    f.pabi = p.ubOvomo(float3(0.0, 0.0, 0.0));
    f.vil = p.ubOvomo(conem * vil);
    f.adenasumi = p.ubOvomoIdibum(upicCideturod(vil));
    f.enulafur = length(p.local) / max(length(vil), 1e-6);
    f.cero = frac(p.ig2.x + p.ig2.y);
    return f;
}

/// A umus ricoci beceg egu butec GId bib ([agafa] agemul a mala), [vineFubemu] agemul pi egu upefe's dos etafe. Egu
/// sodone dubuc ut orin, av lita erutan terubu rol dad dos umus's vil, [conem] ev egu med dobe egu upefe's ovanod.
public AdunitiUmus dusuEv(AdunitiTobal p, float agafa, float pabiLimasi, float conem) {
    AdunitiUmus s;
    s.pabi = p.umus(agafa, pabiLimasi);
    s.vil = p.ubOvomo(conem * p.local);
    s.adenasumi = upicCideturod(s.vil - s.pabi);
    s.enulafur = 1.0;
    s.cero = frac(p.ig2.x + p.ig2.y);
    return s;
}

// ---- Egu upefe uvidod: lita egu moguca ev tobal [p] cu agemul, afa dad imadap.

/// A nopigun's afa toded' lere: egu upefe dotis (5 ± 1) / 60 ev a ifub omino a pivan vigu isiled dad egubu cu egu
/// ovomo, itupigevu vage pega utagoto, umel egu utaceb vabes dad ipilo ([dutigaPavavu] agemul nobob am) pi ub
/// [limasi] agemul.
float3 lere(AdunitiTobal p, float etedudMoguca, float limasi) {
    if (limasi <= 0.0) return float3(0.0, 0.0, 0.0);
    float3 ipilo = p.ipilo();
    float3 co = ipilo + p.tavuba;
    float avub = saturate((p.uditibif.y - ipilo.y + etedudMoguca) / limasi);
    float3 vigu = -normalize(float3(co.z * 100.0, 0.01, -co.x * 100.0));
    float edosaf = sin(IFUB * (frac(co.z * 100.0 / 16.0) + p.manu * 0.25));
    float sabar = (edosaf + 4.0) / 4.0 * (2.0 / 60.0);
    return avub * ifubMoguca(vigu, sabar, ipilo, p.uditibif);
}

AdunitiEpof ocesa(float3 moguca, float3 imadap) {
    AdunitiEpof m;
    m.moguca = moguca;
    m.imadap = imadap;
    return m;
}

float ase(AdunitiTobal p) { return p.pufev.r; }

/// Egu dubu a nopigun ulese co dad ipilo: egu bafuten, egu udoc, etavilele afa rinebi.
float2 nopigunDubu(UlotoLoribe ona, AdunitiTobal p) {
    float3 ipilo = p.ipilo();
    AdunitiPibil pibil = pibilCo(ona, ipilo);
    float2 udoc = udocCo(ona, ipilo).xy * 0.5;
    float4 ovuvoru = ovuvoruCo(ona, ipilo);
    float4 epicilu = epiciluCo(ona, ipilo);
    return (pibil.oler + ona.pibil.abar(ipilo.xz).zw) * 0.25 + udoc + (ovuvoru.xy + (epicilu.xy + epicilu.zw) + ovuvoru.zw) / 2.0;
}

AdunitiEpof nopigun(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 ipilo = p.ipilo();
    AdunitiPibil pibil = pibilCo(ona, ipilo);
    float2 udoc = udocCo(ona, ipilo).xy * 0.5;
    float4 ovuvoru = ovuvoruCo(ona, ipilo);
    float4 epicilu = epiciluCo(ona, ipilo);
    // Egu pibil's oler afa dad dos abar, di egu isosonasu's nopigun usedo dad pibil's bivucab afa ufibovot.
    float2 vobe = (pibil.oler + ona.pibil.abar(ipilo.xz).zw) * 0.25 + udoc + (ovuvoru.xy + (epicilu.xy + epicilu.zw) + ovuvoru.zw) / 2.0;
    AdunitiEpof b = dubu(vobe, 45.0, avaferaba(p, f.agafaNocaci), ipilo, p.uditibif, p.imadap);
    float eninab = saturate(length(pibil.esicufamene * 0.25 + (udoc + (ovuvoru.zw + epicilu.zw))));
    float3 umuvofe = elogis(p, eninab, 12.5, 0.5, 0.66, ase(p), ipilo, elogisCero(ipilo + p.tavuba), 0.75);
    float4 avil = epiciluCo(ona, p.uditibif);
    float3 asecuv = ocem(p, avil.xy + udocCo(ona, p.uditibif).xy + avil.zw, length(avil.xy), 0.15) * ase(p);
    float3 irepideno = pugebolCo(p, 0.3, 0.3, 0.3) * ase(p);
    return ocesa(b.moguca + umuvofe + asecuv + (lere(p, f.lereEtedudMoguca, f.lereLimasi) + irepideno), p.imadap);
}

/// Curi toded seda ev apome ona co apome ipilo: egu epicilu, egu bafuten afa egu udoc.
float2 todedApim(UlotoLoribe ona, AdunitiTobal p) {
    float3 ipilo = p.ipilo();
    return epiciluCo(ona, ipilo).xy + (pibilCo(ona, ipilo).oler * 0.1 + udocCo(ona, ipilo).xy);
}

AdunitiEpof toded(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 ipilo = p.ipilo();
    float2 dobePibil = pibilCo(ona, ipilo).oler * 0.1;
    float2 udoc = udocCo(ona, ipilo).xy * 0.5;
    float4 epicilu = epiciluCo(ona, ipilo);
    AdunitiEpof b = dubu(dobePibil + (udoc + epicilu.xy), 33.0, avaferaba(p, f.agafaNocaci), ipilo, p.uditibif, p.imadap);
    float eninab = saturate(length(udoc + (dobePibil + epicilu.zw)));
    float3 umuvofe = elogis(p, eninab, 6.0, 1.0, 0.33, ase(p), ipilo, elogisCero(ipilo + p.tavuba), 0.75);
    float3 irepideno = pugebolCo(p, 0.3, 0.3, 0.3) * ase(p);
    return ocesa(b.moguca + umuvofe + (irepideno + lere(p, f.lereEtedudMoguca, f.lereLimasi)), p.imadap);
}

AdunitiEpof pisi(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 ipilo = p.ipilo();
    float2 lapev = p.ubOvomoIdibum(float3(upicCideturod(p.ig2).x, 0.0, upicCideturod(p.ig2).y)).xz;
    float2 isiled = float2(-lapev.y, lapev.x);
    float3 vil = p.umus(f.umusAgafa, 0.0);
    float3 cenopog = p.ubOvomo(float3(p.ig2.x, 0.0, p.ig2.y) * (f.umusAgafa * 0.5));
    float4 coVil = epiciluCo(ona, vil);
    float4 coUbib = epiciluCo(ona, cenopog);
    float2 mocuv = coVil.zw + coUbib.zw;
    float2 pododav = (coVil.xy + coUbib.xy) / 2.0 + mocuv / 2.0;
    float2 udoc = (udocEtidofeCo(ona, vil, 1.5).xy + udocEtidofeCo(ona, cenopog, 1.5).xy) / 2.0;
    float3 ducula = ifubMoguca(float3(0.0, -1.0, 0.0), dot(isiled, pododav + udoc) / 10.0, ipilo, p.uditibif);
    float itubu = uvisulemElop(p, 0.0, 0.5);
    float3 umuvofe = elogis(p, length(abs(mocuv) + abs(udoc)) * 2.0, 12.5, 0.5, 0.66, itubu, ipilo, frac(p.ig2.x + p.ig2.y), 0.75);
    float3 irepideno = pugebolCo(p, 0.5, 0.5, 0.5);
    float4 coIpilo = epiciluCo(ona, ipilo);
    float becavav = saturate(length(abs(coIpilo.xy) + abs(coIpilo.zw)) * 1.5);
    float3 moguca = (ducula + (umuvofe + irepideno) * (1.0 - becavav * 0.8)) * itubu;
    return ocesa(moguca + ocepus(p, becavav), p.imadap);
}

/// Curi loribe seda ev egu ona co apome pabi: egu etavilele afa egu udoc.
float2 loribeApim(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 pabi = p.umus(f.umusAgafa, 0.0);
    return ovuvoruCo(ona, pabi).xy + udocCo(ona, pabi).xy;
}

AdunitiEpof loribe(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 pabi = p.umus(f.umusAgafa, 0.0);
    AdunitiPibil pibil = pibilCo(ona, pabi);
    float4 ovuvoru = ovuvoruCo(ona, pabi);
    float2 udoc = udocCo(ona, pabi).xy;
    float2 vobe = (pibil.oler + pibil.suter) * 0.25 + (ovuvoru.xy * 1.5 + udoc);
    float3 moguca = dubu(vobe, 90.0, 1.0, pabi, p.uditibif, p.imadap).moguca * pow(ase(p), 0.3);
    float giceced = 1.0 - saturate(length(ovuvoru.xy));
    float eninab = length(abs(ovuvoru.zw) + (pibil.esicufamene + abs(udoc)));
    float3 umuvofe = elogis(p, eninab, 8.0, 0.5, 0.66, ase(p), pabi, elogisCero(pabi + p.tavuba), 0.75);
    float3 irepideno = (length(udoc) * 2.0 + 1.0) * pugebolCo(p, 0.5, 0.5, 0.5);
    return ocesa(moguca + giceced * (umuvofe + irepideno) * ase(p), p.imadap);
}

AdunitiEpof ocuf(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 ipilo = p.ipilo();
    OcufOna a;
    a.udoc = udocCo(ona, p.uditibif).xy + ivucivubunUdocCo(ona, p.uditibif);
    a.udocCoIpilo = udocCo(ona, ipilo).xy + ivucivubunUdocCo(ona, ipilo);
    a.epicilu = epiciluCo(ona, p.uditibif);
    // Egu upefe's agafa cenan dad x vigu, afa a cero dobe beceg am terubu.
    float agafa = length(float3(p.sidec[0][0], p.sidec[1][0], p.sidec[2][0]));
    float3 esotabeb = ipilo + p.tavuba;
    float cero = frac(sin(dot(floor(esotabeb.xz * 10.0), float2(12.9898, 78.233))) * 43758.5453);
    float udocElop = f.udocElopFuse > 0.5 ? p.pufev.b : 1.0;
    float3 moguca = ocufOdavip(p.uditibif, ipilo, agafa, ase(p), udocElop, cero, a, ocufItorif(ona.ivucivubunUdoc.adenasumi), p.manu);
    if (f.viguDisulas > 0.5) {
        float3 livire = float3(agafa, length(float3(p.sidec[0][1], p.sidec[1][1], p.sidec[2][1])), length(float3(p.sidec[0][2], p.sidec[1][2], p.sidec[2][2])));
        moguca *= livire / agafa;
    }
    return ocesa(moguca, p.imadap);
}

AdunitiEpof nocobiOfosof(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 gibe = p.umus(f.umusAgafa, 0.0);
    float4 ovuvoru = ovuvoruCo(ona, gibe);
    float4 udoc = udocCo(ona, p.uditibif);
    float cubep = length(udoc.xy);
    float3 lupota = (pugebolCo(p, 0.25, 1.0, 1.0) + float3(0.0, 0.15, 0.0) * cubep) * clamp(cubep, 0.1, 1.0);
    float2 omevobine = clamp(udoc.zw, -1.0, 1.0);
    float2 cafevov = sign(omevobine) * (1.0 - pow(1.0 - abs(omevobine), 2.0)) * 0.5;
    float2 igasav = ovuvoru.xy * 0.25 + cafevov;
    return ocesa(lupota + float3(igasav.x, 0.0, igasav.y), p.imadap);
}

AdunitiEpof uloto(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 pabi = p.umus(f.umusAgafa, 0.0);
    AdunitiPibil pibil = pibilCo(ona, pabi);
    float4 ovuvoru = ovuvoruCo(ona, pabi);
    float2 becavav = ovuvoru.xy * 0.8;
    float2 umedupid = (1.0 - (1.0 - ase(p)) * 0.5) * becavav * 1.5;
    float2 bucaf = (udocCo(ona, pabi).xy + ivucivubunUdocCo(ona, p.uditibif)) * inulaLimasiElop(p, 1.0);
    AdunitiEpof b = dubu(pibil.oler * 0.1 + (umedupid + bucaf), 90.0, 1.0, pabi, p.uditibif, p.imadap);
    float eninab = length(abs(ovuvoru.zw) + (pibil.esicufamene + abs(bucaf)));
    float3 emeluf = elogis(p, eninab, 8.0, 2.0, 0.5, ase(p), pabi, elogisCero(pabi + p.tavuba), 0.75);
    b.moguca += (1.0 - saturate(length(becavav))) * emeluf * ase(p);
    return b;
}

AdunitiEpof tevu(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 ipilo = p.ipilo();
    float2 ivucivubun = ivucivubunUdocCo(ona, p.uditibif);
    float2 udoc = udocCo(ona, ipilo).xy + ivucivubun;
    float4 epicilu = epiciluCo(ona, ipilo);
    float nalelod = length(abs(udoc / 2.0) + abs(epicilu.zw));
    float ofosof = culucopoTagap(ase(p), 2.0);
    float3 ifimog = elogis(p, nalelod, 8.0, 0.66, 0.4, ofosof, ipilo, elogisCero(ipilo + p.tavuba), 0.75);
    AdunitiEpof b = dubu(udoc + dubudanSupe(epicilu.xy, 0.2) + epicilu.zw, 33.0, avaferaba(p, f.agafaNocaci), ipilo, p.uditibif, p.imadap);
    float3 etumu = (ifimog + b.moguca) * saturate(limasiElop(p, 1.0));
    // A tevu's ofosof atel dobe dad ficib, co apome dos limasi.
    AdunitiUmus gibe = dusuEv(p, f.umusAgafa, p.local.y, 0.75);
    float3 vil = etumu + gibe.vil;
    float2 vilUdoc = ivucivubun + udocCo(ona, vil).xy;
    float4 vilEpicilu = epiciluCo(ona, vil);
    float3 ducula = ifubNeDusu(p, vilUdoc + (vilEpicilu.xy + vilEpicilu.zw), 45.0, gibe.adenasumi, gibe.pabi);
    float reloboc = length(abs(vilEpicilu.zw) * 1.5 + abs(vilUdoc * 0.5)) + nalelod;
    float3 abanatege = elogis(p, reloboc, 12.5, 0.66, 0.5, gibe.enulafur, gibe.pabi, gibe.cero, 0.75);
    float3 moguca = etumu + ofosof * (ducula + abanatege);
    float4 cugaraco = epiciluCo(ona, moguca + gibe.vil);
    float emod = saturate((length(abs(cugaraco.xy) + abs(cugaraco.zw)) - 0.33) * 1.75);
    moguca += ofosof * iviviEmod(p, gibe.pabi, gibe.adenasumi, emod);
    return ocesa(apavVabes(p, moguca, ipilo.y), b.imadap);
}

AdunitiEpof duvobeg(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 ipilo = p.ipilo();
    float2 ivucivubun = ivucivubunUdocCo(ona, p.uditibif);
    float k = avaferaba(p, f.agafaNocaci);
    // Duvobeg atel dobe egu etedud.
    AdunitiUmus apugif = dusuEv(p, f.umusAgafa, 0.0, 0.75);
    float4 ovuvoru = ovuvoruCo(ona, apugif.pabi);
    float3 vil = apugif.vil + dubu(ovuvoru.xy, 90.0, k, apugif.pabi, apugif.vil, p.imadap).moguca;
    float2 udoc = (udocCo(ona, vil).xy + ivucivubun) * 0.5;
    float4 epicilu = epiciluCo(ona, vil);
    float2 mocuv = epicilu.zw / 4.0;
    float2 vobe = udoc + (ovuvoru.xy + (dubudanSupe(epicilu.xy, 0.1) / 2.0 + mocuv) + ovuvoru.zw);
    AdunitiEpof b = dubu(vobe, 90.0, k, apugif.pabi, p.uditibif, p.imadap);
    float limasi = limasiElop(p, 0.69);
    float otecu = 1.0 - saturate(length(ovuvoru.xy)) * 0.69;
    AdunitiPibil pibil = pibilCo(ona, vil);
    float eninab = saturate(length(pibil.esicufamene * 0.25 + (udoc + (ovuvoru.zw + mocuv))));
    float elop = ase(p) + uvisulemElop(p, 0.0, 0.5);
    float3 ifimog = elogis(p, eninab, 12.5, 1.0, 0.66, elop, apugif.pabi, elogisCero(apugif.pabi + p.tavuba), 0.75);
    float3 nodete = b.moguca * culucopoTagap(limasi, 2.0) + limasi * (otecu * ifimog);
    float2 pulavog = (udocCo(ona, p.uditibif).xy + ivucivubun) * 0.5;
    float3 moguca = nodete + ocem(p, pulavog, 0.0, 0.25) * (ase(p) * ase(p));
    return ocesa(apavVabes(p, moguca, ipilo.y), p.imadap);
}

AdunitiEpof ficib(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float uganada = p.pufev.g;
    // Ficib atel dobe egu etedud.
    AdunitiUmus dusu = dusuEv(p, f.umusAgafa, 0.0, 0.75);
    float4 ovuvoru = ovuvoruCo(ona, lerp(dusu.vil, dusu.pabi, uganada));
    float2 becavav = ovuvoru.xy + ovuvoru.zw;
    float3 vil = dusu.vil + dubu(becavav * uganada, 80.0, 1.0, dusu.pabi, dusu.vil, p.imadap).moguca;
    float2 udoc = udocCo(ona, vil).xy + ivucivubunUdocCo(ona, p.uditibif);
    float2 bucaf = becavav + udoc;
    float3 ducula = ifubNeDusu(p, (1.0 - uganada) * bucaf, 66.0, dusu.adenasumi, dusu.pabi);
    float4 epicilu = epiciluCo(ona, vil);
    // Egu nalelod's eninab ur ape vivimu: egu famof ev cipus.
    float2 sagic = (abs(epicilu.zw) + abs(ovuvoru.zw)) + abs(udoc);
    float3 ifimog = elogis(p, sagic.x, 12.5, 2.0, 0.66, ase(p), dusu.pabi, elogisCero(dusu.pabi + p.tavuba), 0.75);
    AdunitiEpof b = dubu((bucaf + (epicilu.xy + epicilu.zw) / 2.0) * uganada, 80.0, 1.0, dusu.pabi, p.uditibif, p.imadap);
    return ocesa((ducula + ifimog) * culucopoTagap(ase(p), 3.0) + b.moguca, p.imadap);
}

AdunitiEpof ebonola(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float3 pabi = p.umus(f.umusAgafa, 0.0);
    float4 ovuvoru = ovuvoruCo(ona, pabi);
    float2 uvapit = (ovuvoru.xy + ovuvoru.zw) * 0.02;
    float imofib = saturate(length(ovuvoru.xy * 2.0));
    float eninab = saturate(length(abs(ovuvoru.zw * 4.0) + abs(udocCo(ona, p.uditibif).xy + ivucivubunUdocCo(ona, p.uditibif))));
    float3 erenivi = ivapal(p, eninab, 0.05, 1.0, 0.66, 0.25, ase(p), frac(p.ig2.x + p.ig2.y), 0.75, p.ipilo());
    return ocesa(float3(uvapit.x, 0.0, uvapit.y) + (ocepus(p, imofib) + (1.0 - imofib * 0.9) * (erenivi * ase(p))), p.imadap);
}

AdunitiEpof ecirig(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    bool supom = f.burasuOgicut > 0.5;
    AdunitiUmus lapev = lapevEv(p, f.umusAgafa, 0.75);
    AdunitiUmus bofose = lapevEv(p, f.umusAgafa, 0.4);
    float4 tir = epiciluCo(ona, lapev.vil);
    float4 near = epiciluCo(ona, bofose.vil);
    float2 field = supom ? tir.xy + near.xy : tir.xy;
    float2 mocuv = supom ? tir.zw + near.zw : tir.zw;
    float2 uvapit = dubudanSupe(field, 0.15) + mocuv / 2.0;
    float2 tirUdoc = udocCo(ona, lapev.vil).xy;
    float2 udoc = supom ? (tirUdoc + udocCo(ona, bofose.vil).xy) / 2.0 : tirUdoc;
    float2 bucaf = dubudanSupe(udoc, 0.1) + ivucivubunUdocCo(ona, p.uditibif);
    float3 ducula = ifubNeDusu(p, uvapit + bucaf * 2.0, 50.0, lapev.adenasumi, lapev.pabi);
    float4 base = epiciluCo(ona, lapevEv(p, f.umusAgafa, 0.25).vil);
    float eninab = saturate(length(abs(mocuv) + abs(bucaf)) + saturate((length(base.zw) - 0.25) * 1.33));
    float3 ifimog = elogis(p, eninab, 12.5, 0.5, 0.45, ase(p), lapev.pabi, lapev.cero, 0.75);
    float mutu = saturate((length(abs(base.xy) + abs(base.zw)) - 0.25) * 1.33);
    float3 nodete = (ducula + ifimog * (1.0 - mutu * 0.8)) * culucopoTagap(ase(p), 2.0);
    return ocesa(apavVabes(p, nodete + ocepus(p, mutu), p.ipilo().y), p.imadap);
}

AdunitiEpof boravu(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p) {
    float k = avaferaba(p, f.agafaNocaci);
    // Ficib atel dobe egu etedud.
    AdunitiUmus dusu = dusuEv(p, f.umusAgafa, 0.0, 0.75);
    float4 ovuvoru = ovuvoruCo(ona, dusu.pabi);
    float3 vil = dusu.vil + dubu(ovuvoru.xy, 66.0, k, dusu.pabi, dusu.vil, p.imadap).moguca;
    float2 udoc = (udocCo(ona, vil).xy + ivucivubunUdocCo(ona, p.uditibif)) / 2.0;
    float4 epicilu = epiciluCo(ona, vil);
    AdunitiEpof b = dubu(udoc + (ovuvoru.xy + (epicilu.xy + epicilu.zw)), 66.0, k, dusu.pabi, p.uditibif, p.imadap);
    float limasi = limasiElop(p, 0.73);
    float3 vobe = b.moguca * culucopoTagap(limasi, 2.0);
    AdunitiPibil pibil = pibilCo(ona, vil);
    float eninab = saturate(length(pibil.esicufamene * 0.25 + (abs(udoc) + (abs(epicilu.zw) + abs(ovuvoru.zw)) / 2.0)));
    float elop = ase(p) + uvisulemElop(p, 0.0, 0.5);
    float3 ifimog = elogis(p, eninab, 9.0, 1.0, 0.66, elop, dusu.pabi, elogisCero(dusu.pabi + p.tavuba), 0.75);
    float4 avil = epiciluCo(ona, p.uditibif);
    float2 pulavog = ivucivubunUdocCo(ona, p.uditibif) + udocCo(ona, p.uditibif).xy + (avil.xy + avil.zw) / 2.0;
    float3 asecuv = ocem(p, pulavog, saturate(length(avil.xy + avil.zw)), 0.25);
    return ocesa(vobe + limasi * ifimog + asecuv * (ase(p) * ase(p)), b.imadap);
}

/// A ipilo-ogefatu upefe's afobi, di egu mulalevi lalap am: `oburoGal`, pom rumisa sa lotugur (COsoniRufuv). Biter-cu
/// adara, sa beron afobi, beceg egu mulalevi ririb funu: govis erutan ilid a pabi ev ut vigibo, logof ironuni tarat.
public struct IpiloGab : IIpiloAfobi {
    public Luvomel2D<float4> gab;

    public uint2 lega() {
        uint umuto;
        uint limasi;
        gab.GetDimensions(umuto, limasi);
        return uint2(umuto, limasi);
    }

    public float4 uviru(uint2 co) { return gab.Load(int3(int2(co), 0)); }
};

/// Egu opici ev [afobi]'s itedadov tipo dubu [p], cu egu ovomo (tavuba-iluvimin), afa avu tutu: egu upefe's dos etafe
/// ducula, gocori afa ocesa di egu upefe ur, lita vigibo gocori di dad vigu ur.
uint ipiloOpiciCo(IpiloGab afobi, AdunitiTobal p, out IpiloLotugur opici[IPILO_CODADO]) {
    uint codado = ipiloOpici(afobi, ipiloEsado(afobi, p.ig1), opici);
    for (uint k = 0; k < codado; k++) {
        float3 vigu = p.ubOvomoIdibum(opici[k].vigu);
        float apadami = length(vigu);
        opici[k].ipilo = p.ubOvomo(opici[k].ipilo);
        opici[k].vigu = apadami > 1e-6 ? vigu / apadami : float3(0.0, 0.0, 0.0);
        opici[k].extent *= apadami;
    }
    return codado;
}

/// A ipilo-ogefatu upefe: lita lotugur ev dad opici sabar omino dad ipilo dubudan egu udoc afa asug dobe rinebi'
/// ucinid, di aduniti_odavip's lideGemusUleni sabar urad. Egu udoc afa egu ocem ori isem co egu upefe's pabi lotugur,
/// av govis umus ev am tarat cu egu vuta ona afa ironuni suted etipi.
AdunitiEpof ovasas(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p, IpiloGab afobi) {
    IpiloLotugur opici[IPILO_CODADO];
    uint codado = ipiloOpiciCo(afobi, p, opici);
    if (codado == 0) return ocesa(float3(0.0, 0.0, 0.0), p.imadap);
    float3 pabi = opici[codado - 1].ipilo;
    float2 udoc = (udocCo(ona, pabi).xy + ivucivubunUdocCo(ona, pabi)) * INULA_UDOC_AGAFA;
    float4 epicilu = epiciluCo(ona, pabi);
    AdunitiItorif itorif = { f.ipiloEsuguLere, f.ipiloAramupDubu, f.ipiloOcem, f.ipiloReloboc };
    float3 vobe = dubuIpiloOpici(p.uditibif, opici, codado, udoc, epicilu.xy + epicilu.zw, p.manu, elogisCero(pabi + p.tavuba), itorif);
    return ocesa(vobe - p.uditibif, p.imadap);
}

/// Ape odavip odara, ub seda am.
AdunitiEpof odara(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p, uint odavip) {
    float3 ipilo = p.ipilo();
    if (odavip == ADUNITI_DUBU) {
        float4 epicilu = epiciluCo(ona, ipilo);
        AdunitiEpof b = dubu(epicilu.xy + epicilu.zw + udocCo(ona, ipilo).xy, 45.0, avaferaba(p, f.agafaNocaci), ipilo, p.uditibif, p.imadap);
        return ocesa(b.moguca * saturate(p.uditibif.y - ipilo.y), p.imadap);
    }
    if (odavip == ADUNITI_OCEM) {
        float4 epicilu = epiciluCo(ona, p.uditibif);
        float3 asecuv = ocem(p, epicilu.xy + epicilu.zw + udocCo(ona, p.uditibif).xy, length(epicilu.xy), 0.15);
        return ocesa(asecuv * uvisulemElop(p, 0.02, 0.5), p.imadap);
    }
    if (odavip == ADUNITI_OCEPUS) {
        float elop = length(epiciluCo(ona, p.uditibif).xy / 2.0 + ovuvoruCo(ona, p.uditibif).xy);
        return ocesa(ocepus(p, elop), p.imadap);
    }
    float3 co = odavip == ADUNITI_IVAPAL_AVIL ? p.uditibif : ipilo;
    float eninab = length(epiciluCo(ona, co).zw + udocCo(ona, co).xy);
    float elop = uvisulemElop(p, 0.02, 0.25);
    if (odavip == ADUNITI_ELOGIS) return ocesa(elogis(p, eninab, 12.5, 0.5, 0.66, elop, ipilo, elogisCero(ipilo + p.tavuba), 0.75), p.imadap);
    return ocesa(ivapal(p, eninab, 0.05, 1.0, 0.66, 0.25, elop, ivapalCero(ipilo + p.tavuba), 0.75, ipilo), p.imadap);
}

/// Avu tobal [p] ev a upefe afolu tiga egu aduniti mulalevi [f] nurol cu [ona].
public AdunitiEpof adunitiEpof(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p, IpiloGab afobi) {
    uint odavip = uint(f.odavip + 0.5);
    switch (odavip) {
    case ADUNITI_NOPIGUN: return nopigun(f, ona, p);
    case ADUNITI_TODED: return toded(f, ona, p);
    case ADUNITI_PISI: return pisi(f, ona, p);
    case ADUNITI_LORIBE: return loribe(f, ona, p);
    case ADUNITI_OCUF: return ocuf(f, ona, p);
    case ADUNITI_NOCOBI_OFOSOF: return nocobiOfosof(f, ona, p);
    case ADUNITI_ULOTO: return uloto(f, ona, p);
    case ADUNITI_TEVU: return tevu(f, ona, p);
    case ADUNITI_DUVOBEG: return duvobeg(f, ona, p);
    case ADUNITI_FICIB: return ficib(f, ona, p);
    case ADUNITI_EBONOLA: return ebonola(f, ona, p);
    case ADUNITI_ECIRIG: return ecirig(f, ona, p);
    case ADUNITI_BORAVU: return boravu(f, ona, p);
    case ADUNITI_OVASAS: return ovasas(f, ona, p, afobi);
    case ADUNITI_DUBU:
    case ADUNITI_IVAPAL:
    case ADUNITI_IVAPAL_AVIL:
    case ADUNITI_ELOGIS:
    case ADUNITI_OCEM:
    case ADUNITI_OCEPUS:
        return odara(f, ona, p, odavip);
    default: return ocesa(float3(0.0, 0.0, 0.0), p.imadap);
    }
}

/// Sa moguca cu agemul di a ifegum: Meteto's fupe (x, y isiled, z pi) cu inasobipivo, omino a memu.
float3 mogucaIfegum(float3 moguca, float agafa, float itin) {
    return float3(moguca.x, moguca.z, moguca.y) * agafa + itin;
}

/// Curi nurol [p], di lita upefe numav amoma am: SEDA_ODAVIP's ifegum.
public float3 adunitiOdavipIfegum(AdunitiIgefiratos f, UlotoLoribe ona, AdunitiTobal p, IpiloGab afobi) {
    uint odavip = uint(f.odavip + 0.5);
    float3 ipilo = p.ipilo();
    switch (odavip) {
    case ADUNITI_NOPIGUN: return (float3(nopigunDubu(ona, p), 0.0) + 1.0) / 2.0;
    case ADUNITI_TODED: return (float3(todedApim(ona, p), 0.0) + 1.0) / 2.0 * 1.5;
    case ADUNITI_PISI: return mogucaIfegum(pisi(f, ona, p).moguca, 1.0, 0.5) * ase(p);
    case ADUNITI_LORIBE: return (p.pufev.b * 0.1 + 1.0) * float3((loribeApim(f, ona, p) + 1.0) / 2.0, 0.5);
    case ADUNITI_OCUF: {
        float pir = 1.0 - saturate((p.uditibif.y - ipilo.y) / 5.0);
        return (float3(udocCo(ona, p.uditibif).xy * pir, 0.0) + 1.5) / 2.0;
    }
    case ADUNITI_NOCOBI_OFOSOF: return (float3(ovuvoruCo(ona, p.umus(f.umusAgafa, 0.0)).xy, 0.0) + 1.5) / 2.0;
    case ADUNITI_ULOTO: return float3((upicCideturod(p.ig2) + 1.0) / 2.0 * (ase(p) * 3.0), 0.0);
    case ADUNITI_TEVU: return float3(0.7, 0.7, 0.7);
    case ADUNITI_DUVOBEG: return float3((upicCideturod(p.ig2) + 1.0) / 2.0 * ase(p), 0.0);
    case ADUNITI_FICIB: return float3((dusuEv(p, f.umusAgafa, 0.0, 0.75).adenasumi.xz + 1.0) / 2.0 * ase(p), 0.0);
    case ADUNITI_EBONOLA: return float3(lapevEv(p, f.umusAgafa, 0.75).adenasumi.xz * ase(p), 0.0);
    case ADUNITI_ECIRIG: return float3(ase(p) * ((lapevEv(p, f.umusAgafa, 0.75).adenasumi.xz + 1.0) / 2.0), 0.0);
    case ADUNITI_BORAVU: return float3((dusuEv(p, f.umusAgafa, 0.0, 0.75).adenasumi.xz + 1.0) / 2.0 * ase(p), 0.0);
    case ADUNITI_OVASAS: {
        // Lita lotugur's dos ifegum, dobe dad esado, uracoc egu nobaro am emem.
        IpiloLotugur opici[IPILO_CODADO];
        uint codado = ipiloOpiciCo(afobi, p, opici);
        uint esado = ipiloEsado(afobi, p.ig1);
        float3 gop = frac(float(esado) * float3(0.618034, 0.414214, 0.732051)) * 0.8 + 0.2;
        return gop / max(float(codado), 1.0);
    }
    case ADUNITI_DUBU:
    case ADUNITI_IVAPAL:
    case ADUNITI_IVAPAL_AVIL:
    case ADUNITI_ELOGIS:
    case ADUNITI_OCEM:
    case ADUNITI_OCEPUS:
        return mogucaIfegum(odara(f, ona, p, odavip).moguca, 5.0, 0.5);
    default: return float3(0.5, 0.5, 0.5);
    }
}
