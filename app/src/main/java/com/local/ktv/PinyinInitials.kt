package com.local.ktv

/**
 * 常用汉字 → 拼音首字母映射（取自官方 Muse 曲库歌手表 name/name_cap 对齐结果）。
 * 供不带拼音列的本地多聚曲库按拼音简码检索歌手/歌名时兜底使用。
 */
internal object PinyinInitials {
    private const val DATA =
        "一Y丁D七Q万W丈Z三S上S下X不B与Y丐G丑C专Z且Q世S丘Q丙B业Y丛C东D丝S丞C丢D两L严Y丧S丨G个G丫Y中Z丰F串C临L丶Z丸W丹D为W主Z丽L举J乃N乄W久J么M义Y之Z乌W乎H乐Y乒P" +
        "乓P乔Q乕H乖G乘C乙Y九J乞Q也Y习X乡X书S买M乱L乾Q了L予Y争Z亊S事S二E于Y云Y互H亓Q五W井J亚Y亜Y亞Y亡W亢K交J亦Y产C亨H亩M享X京J亭T亮L亲Q人R亿Y什S仁R仃D仄Z仇Q今J" +
        "介J从C仑L仓C仔Z仕S他T付F仙X仝T仟Q代D令L以Y仨S仪Y们M仰Y仲Z件J价J任R份F仿F企Q伃Y伈X伊Y伍W伏F伐F休X众Z优Y伙H会H伝Y伞S伟W传C伢Y伤S伦L伪W伯B伴B伶L伸S似S伽G" +
        "但D位W低D住Z佐Z佑Y体T何H佘S余Y佚Y佛F作Z佟T你N佤W佩P佬L佰B佳J佶J佼J使S侃K來L例L侍S侑Y侗D供G依Y侠X侣L侦Z侧C侨Q侬N侯H侵Q便B俄E俊J俏Q俐L俗S俚L保B俞Y信X俣Y" +
        "俨Y俩L俪L俭J修X俱J俸F俺A倉C倍B倒D倔J候H倚Y借J倦J倩Q倪N倬Z倮L值Z倾Q偁C偆C假J偌R偏P偐Y偒T偙D做Z停T偝B偟H健J偪B偭M偲C側C偶O偷T偸T偺Z偼J傀G傅F傈L傎D傏T傑J" +
        "傒X傕J備B傜Y傝T傢J傣D储C傫L傲A傻S傾Q傿Y僀D僉Q僎Z像X僑Q僔Z僖X僘C僞W僟J僥J僧S僩X僮T僲X僳S僵J儀Y億Y儉J儊C儋D儐B儒R儔C儕C儗N儘J儞N儡L優Y儿E兀W允Y元Y兄X充C" +
        "兆Z先X光G克K児E兑D兒E兔T党D兜D入R全Q兩L八B公G六L兮X兰L共G关G兴X兵B其Q具J典D兹Z养Y兽S冀J内N冈G冉R册C再Z冒M冗R写X军J农N冠G冢Z冥M冧L冬D冯F冰B冲C决J冴H况K" +
        "冶Y冷L冻D冼X冽L净J准Z凇S凉L凌L减J凑C凛L凜L凝N几J凡F凤F凪Z凭P凯K凰H凱K凳D凶X凸T凹A出C击J函H刀D刁D刃R分F切Q刑X划H列L刘L则Z刚G创C初C判P刨B利L别B到D制Z刷S" +
        "刹C刺C刻K前Q剑J剧J剩S剪J副F劈P劉L力L办B功G加J务W动D助Z努N劫J劭S励L劲J劳L劼J势S勃B勇Y勉M勋X勍Q勐M勒L勝S勤Q勰X勳X勺S勾G勿W匀Y包B匆C匕B化H北B匠J匡K匪F匹P" +
        "区Q医Y十S千Q卅S升S午W卉H半B华H协X卑B卓Z单D卖M南N博B卜B卞B卟B占Z卡K卢L卤L卦G卧W卫W卯M印Y危W卲S即J却Q卷J卿Q厂C厅T历L厉L压Y厌Y厘L厚H原Y厦S厨C去Q县X叁S参C" +
        "又Y叉C及J友Y双S反F发F叔S叕Z取Q受S变B叙X叠D叡R口K古G句J另L叨D叩K只Z叫J召Z叭B叮D可K台T史S右Y叶Y号H司S叹T叻L叽J吃C各G吆Y合H吉J吊D同T名M后H吐T向X吒Z吕L吖Y" +
        "吗M君J吞T吟Y吠F否F吧B吨D含H听T启Q吱Z吳W吴W吶N吸X吹C吻W吼H吾W呀Y呂L呆D呈C告G呐N呓Y呗B员Y呛Q呜W呢N呤L呦Y周Z呱G味W呵H呶N呷G呸P呼H命M咋Z和H咏Y咒Z咔K咕G咖K" +
        "咚D咛N咩M咪M咬Y咯G咲X咸X咻X咿Y哀A品P哆D哇W哈H哉Z响X哎A哏G哑Y哒D哔B哗H哚D哝N哟Y哥G哦O哨S哩L哪N哭K哮X哲Z哼H唇C唉A唏X唐T唔W唠L唤H唥L唧J唯W唰S唱C唻L啃K商S" +
        "啊A啟Q啡F啥S啦L啪P啵B啷L啸X啼T啾J喂W喃N善S喆Z喇L喏N喑Y喔O喘C喜X喝H喧X喬Q喱L喵M喻Y喽L嗑K嗒D嗓S嗝G嗣S嗨H嗯N嗳A嗵T嗷A嘀D嘉J嘎G嘘X嘛M嘞L嘟D嘢Y嘣B嘤Y嘬C嘭P" +
        "嘲C嘴Z嘻X嘿H噗P噜L器Q噪Z噶G噻S嚎H嚓C嚣X囊N囍X囚Q四S回H因Y囡N团T囤D囧J园Y困K围W固G国G图T圃P圆Y圈Q圊Q園Y土T圣S在Z圪G圭G地D圳Z场C圻Q圾J坂B均J坊F坎K坏H块K" +
        "坚J坛T坝B坞W坠Z坡P坤K坦T坨T坪P坷K垂C垃L垅L型X垒L垚Y垛D垠Y垣Y垦K垲K埃A埈J埋M城C埖H域Y執Z培P基J埼Q堀K堂T堃K堆D堇J堡B堤D堰Y堺J塑S塔T塘T塚Z塞S填T塾S墀C墁M" +
        "境J墓M増Z墙Q增Z墨M墩D壁B壕H壞H士S壬R壮Z声S壳K壶H壹Y处C备B変B复F夏X夕X外W夙S多D夜Y够G夢M大D天T太T夫F夭Y央Y失S夲T头T夷Y夸K夹J夺D奂H奇Q奈N奉F奋F奎K奏Z契Q" +
        "奔B奕Y奖J套T奚X奢S奥A奨J奫Y奭S女N奴N奶N她T好H如R妃F妄W妆Z妇F妈M妍Y妏W妖Y妘Y妙M妞N妡X妤Y妥T妧W妩W妮N妲D妹M妻Q姆M姈L姊Z始S姌R姐J姑G姒S姓X委W姗S姙R姚Y姜J" +
        "姝S姣J姥L姨Y姫J姬J姮H姳M姵P姸Y姿Z威W娃W娄L娅Y娆R娇J娉P娘N娜N娟J娢H娣D娥E娱Y娴X娶Q娸Q婆P婉W婕J婧J婳H婴Y婵C婶S婷T婼C媁W媃R媄M媒M媚M媛Y媜Z媞S嫁J嫂S嫄Y嫌X" +
        "嫒A嫔P嫚M嫡D嫣Y嫦C嫩N嫫M嬅H嬉X嬛H嬴Y嬷M嬿Y子Z孑J孔K字Z存C孙S孛B孜Z孝X孟M孢B季J孤G学X孩H孪L孫S孽N宁N它T宅Z宇Y守S安A宋S完W宏H宓M宗Z官G宙Z定D宛W宜Y宝B实S" +
        "実S宠C审S客K宣X室S宥Y宪X宫G宮G宰Z害H宴Y宵X家J宸C容R宽K宾B宿S寂J寄J寅Y密M寇K富F寐M寒H寓Y寜N寞M察C寧N寨Z寰H寳B寶B寸C对D寺S寻X导D寿S封F射S将J尉W尊Z小X尐J" +
        "少S尓E尔E尕G尖J尘C尚S尛M尢Y尤Y尧Y就J尸S尹Y尺C尼N尽J尾W局J屁P层C居J屈Q屋W屎S屏P展Z屠T履L屯T山S屹Y屾S屿Y岁S岂Q岐Q岑C岗G岚L岛D岡G岢K岩Y岫X岭L岱D岳Y岷M岸A" +
        "峄Y峙Z峡X峤J峥Z峦L峨E峪Y峯F峰F島D峻J崅Q崇C崎Q崔C崖Y崛J崟Y崧S崴W崽Z嵇J嵘R嵩S嶋D巅D巍W川C州Z巟H巡X巢C工G左Z巧Q巨J巩G巫W差C己J已Y巳S巴B巷X巽X巾J市S布B帅S" +
        "帆F师S希X帏W帕P帘L帛B帝D帥S带D席X帮B常C帽M幂M幕M幡F干G平P年N并B幸X幺Y幻H幼Y幽Y广G庄Z庆Q序X庐L库K应Y底D店D庚G府F庞P废F庥X度D座Z庭T庯B庵A庶S康K庸Y庹T庾Y" +
        "廉L廊L廖L延Y廷T建J开K异Y弃Q弄N弈Y弋Y式S弑S弓G引Y弗F弘H弛C弟D张Z弢T弥M弦X弧H弭M弯W張Z弹D强Q弼B归G当D录L彗H彝Y形X彣W彤T彦Y彧Y彩C彪B彬B彭P彰Z影Y役Y彻C彼B" +
        "往W征Z径J待D很H律L徐X徒T得D御Y循X微W徳D徴Z徵Z德D徹C徽H心X必B忆Y忌J忍R志Z忘W忙M忠Z忧Y快K忱C念N忻X忽H怀H态T怂S怅C怎Z怒N怕P怜L思S怡Y急J性X怨Y怪G总Z怼D怿Y" +
        "恋L恐K恒H恕S恙Y恨H恩E恪K恬T恭G息X恰Q恵H恶E恺K悄Q悉X悌T悍H悔H悟W悠Y悦Y悬X悲B悸J情Q惊J惋W惑H惜X惟W惠H惦D惯G惰D想X惹R愁C愈Y愉Y意Y愔Y愚Y愛A感G愣L愤F愫S愷K" +
        "愿Y慈C慌H慎S慕M慢M慧H慰W慵Y慶Q慷K憙X憨H憬J憾H懂D懋M懒L懵M懿Y戈G戊W戎R戏X成C我W戒J或H战Z戚Q戟J戬J戴D户H戸H戾L房F所S扁B扇S扈H扉F手S才C扎Z扑P扒B打D托T扣K" +
        "执Z扬Y扭N扰R扶F找Z承C技J把B抑Y抒S抓Z投T抖D抗K折Z抚F抠K护H报B披P抱B抹M押Y抽C抿M拂F拇M拉L拌B拍P拐G拒J拓T拔B拖T招Z拜B拟N拢L拥Y拧N择Z括K拯Z拳Q拷K拼P拽Z拾S" +
        "拿N持C挂G指Z挑T挞T挡D挥H挪N振Z挺T挽W捌B捏N捕B捞L损S捡J换H捣D捧P据J捷J授S掉D掌Z排P探T接J控K推T措C描M提T插C握W揭J援Y揽L搁G搏B搜S搞G搭D携X摄S摆B摇Y摊T摘Z" +
        "摩M摸M撒S撕S撞Z撤C撩L播B撸L操C擎Q擦C攀P支Z收S攸Y改G攻G放F政Z故G效X敉M敌D敏M救J敕C敖A教J敛L敢G散S敦D敬J数S敲Q整Z文W斋Z斌B斐F斑B斓L斗D料L斜X斡W斤J斧F斩Z" +
        "断D斯S新X方F於Y施S旅L旋X旎N族Z旖Y旗Q无W既J日R旦D旧J旨Z早Z旬X旭X时S旷K旸Y旺W旻M旼M昀Y昂A昃Z昆K昇S昉F昊H昌C明M昏H易Y昔X昕X昙T昝Z星X映Y春C昨Z昭Z是S昱Y昳D" +
        "昴M昵N昶C昼Z显X晁C時S晃H晋J晏Y晒S晓X晔Y晕Y晖H晗H晚W晞X晟C晢Z晣Z晤W晧H晨C普P景J晰X晴Q晶J智Z晼W暁X暄X暐W暖N暗A暘Y暝M暮M暴B曈T曉X曌Z曙S曛X曜Y曦X曰Y曲Q曳Y" +
        "更G書S曹C曺C曼M曽C曾C最Z月Y有Y朋P服F朔S朕Z朗L望W朝C期Q朦M木M未W末M本B札Z术S朱Z朴P朵D朶D机J朽X杀S杂Z权Q杆G杉S杋F李L杏X材C村C杜D杞Q束S杠G条T来L杨Y杭H杯B" +
        "杰J東D杳Y杺X松S板B极J构G析X枕Z林L枚M果G枝Z枢S枣Z枪Q枫F枭X枯K枳Z架J柃L柄B柊Z柏B某M柒Q染R柔R柚Y柜G柠N查C柯K柱Z柳L柴C柽C柾J柿S栀Z标B栈Z栋D栎L栏L树S栓S栖Q" +
        "栗L栘Y校X栢B栩X株Z栫J样Y核H根G格G栾L桀J桂G桃T框K案A桉A桌Z桐T桑S桓H桔J桜Y桠Y桢Z档D桥Q桦H桶T梁L梅M梓Z梗G條T梢S梦M梧W梨L梭S梯T梳S梵F梶W棉M棋Q棍G棒B棕Z棘J" +
        "棚P棠T棣D棨Q森S棱L棵K棹Z棻F棽S椅Y植Z椎C椒J椛H椰Y椿C楂Z楊Y楒S楓F楗J楚C楞L楠N楷K楸Q楹Y楼L楽L概G榄L榆Y榊S榎J榕R榛Z榜B榭X榮R榴L槃P槐H槑M槟B槻G槽C槿J樂L樊F" +
        "樋T樑L樟Z模M樨X横H樫J樰X樱Y樵Q樹S樽Z樾Y橄G橋Q橘J橙C機J橦T橪R橹L檀T檐Y檬M櫹X櫻Y權Q欠Q次C欢H欣X欧O欲Y欹Y款K歆X歇X歌G歘C止Z正Z此C步B武W歩B歪W死S殇S殊S残C" +
        "段D殷Y殿D毅Y毋W母M每M毒D毓Y比B毕B毛M毫H毬Q毯T氏S民M氓M气Q氧Y水S永Y汀T汁Z求Q汇H汉H汎F汐X汕S汗H汜S汝R江J池C污W汤T汪W汭R汲J汶W汽Q汾F沁Q沂Y沃W沄Y沅Y沈S沉C" +
        "沐M沙S沛P沝Z沟G没M沢Z沣F沥L沦L沧C沨F沪H沫M沭S沱T河H沵M沸F油Y治Z沼Z沾Z沿Y泂J泇J泉Q泊P泐L泓H法F泗S泛F泞N泠L泡P波B泣Q泥N注Z泩S泪L泫X泮P泯M泰T泱Y泳Y泷L泸L" +
        "泼P泽Z泾J洁J洋Y洒S洗X洙Z洛L洞D洢Y津J洪H洲Z洵X洸G洺M活H洽Q派P流L浅Q浆J浈Z浊Z济J浏L浑H浒H浓N浔X浙Z浚J浛H浜B浠X浣H浥Y浦P浩H浪L浮F浴Y海H涂T涅N消X涉S涌Y涓J" +
        "涛T涞L涟L涣H涤D润R涧J涨Z涩S涯Y液Y涵H涼L淅X淇Q淋L淏H淑S淖N淘T淞S淡D淦G淩L淮H淯Y淰N深S淳C混H淺Q添T淼M渃R清Q渊Y渐J渔Y渕Y渝Y渟T渠Q渡D渣Z渤B渥W温W渭W港G渲X" +
        "渴K游Y渺M渼M湃P湄M湉T湖H湘X湙Y湛Z湜S湟H湧Y湫J湯T湾W湿S源Y溜L溟M溢Y溥P溦W溪X溫W溯S溱Q溶R溺N滇D滋Z滑H滔T滕T滘J滚G滝L滟Y满M滢Y滨B滴D滿M漂P漆Q漏L漓L演Y漠M" +
        "漩X漪Y漫M漳Z漾Y潆Y潇X潋L潍W潔J潘P潜Q潞L潭T潮C潴Z潹C潼T澄C澈C澍S澎P澐Y澔H澜L澡Z澤Z澧L澪L澳A激J濑L濒B濛M濠H濮P濯Z瀚H瀛Y瀬L灏H火H灬B灭M灯D灰H灵L灶Z灼Z灿C" +
        "炀Y炅J炆W炉L炎Y炒C炖D炘X炙Z炚G炜W炫X炬J炭T炮P炯J炳B炸Z点D炼L炽C烁S烂L烈L烊Y烔T烙L烛Z烜X烟Y烤K烦F烧S烨Y烫T烬J热R烯X烱J烷W烽F焉Y焓H焕H焗J焘D焙B焚F焜K無W" +
        "焦J焯C焰Y焱Y然R煊X煌H煎J煙Y煜Y煤M煦X照Z煮Z熀H熊X熏X熔R熙X熟S熠Y熬A熹X燃R燊S燎L燏Y燕Y燚Y燥Z燮X燿Y爆B爪Z爬P爰Y爱A爵J父F爷Y爸B爹D爺Y爻Y爽S片P版B牌P牙Y牛N" +
        "牟M牡M牢L牧M物W牵Q特T犀X犇B犟J犬Q犯F狂K狄D狍P狐H狒F狗G狙J狠H狩S独D狮S狱Y狸L狼L猎L猛M猜C猩X猪Z猫M猬W献X猴H猷Y猿Y獨D玄X率L玉Y王W玑J玖J玗Y玙Y玛M玟W玠J玥Y" +
        "玦J玩W玫M玮W环H现X玲L玳D玹X玺X玻B珀P珂K珅S珈J珉M珊S珍Z珏J珑L珘Z珞L珠Z珣X珥E珩H班B珮P珲H珺J珽T琀H球Q琅L理L琇X琉L琊Y琍L琎J琏L琚J琛C琢Z琥H琦Q琨K琪Q琬W琭L" +
        "琮C琰Y琳L琴Q琵P琶P琼Q瑀Y瑄X瑒C瑕X瑗Y瑙N瑚H瑛Y瑜Y瑞R瑟S瑠L瑤Y瑧Z瑨J瑩Y瑭T瑰G瑱Z瑶Y瑷A瑾J璁C璃L璇X璋Z璎Y璐L璘L璞P璟J璠F璧B璨C瓒Z瓜G瓢P瓦W瓶P瓷C甄Z甘G甜T" +
        "生S甦S用Y甩S甫F甯N田T由Y甲J申S电D男N甸D町T画H畅C畇Y界J畏W畑T畔P留L畠T略L番F畴C畸J畿J疆J疏S疑Y疗L疙G疯F疼T疾J病B症Z痒Y痕H痛T痞P痣Z痲M痴C瘦S瘩D瘾Y癌A癫D" +
        "登D發F白B百B皂Z的D皆J皇H皎J皓H皖W皙X皝H皮P盆P盈Y益Y盏Z盐Y盒H盖G盗D盘P盛S盟M目M盲M直Z相X盼P盾D省S眉M看K真Z眠M眯M眶K眷J眸M眼Y着Z睛J睡S督D睦M睫J睿R瞌K瞪D" +
        "瞬S瞳T瞻Z瞿Q矛M矜J矢S矣Y知Z矫J短D矮A石S矿K码M砂S砍K研Y砖Z砚Y砥D砰P破P砸Z砺L砾L础C硕S硝X硬Y确Q碎S碑B碗W碟D碧B碰P碳T磁C磊L磐P磨M磬Q礴B示S礼L社S祁Q祈Q祉Z" +
        "祎Y祐Y祖Z祚Z祝Z神S祢M祤Y祥X祭J祯Z祸H祺Q祾L禄L禅C禇Z福F禛Z禤X禧X禹Y离L禾H秀X私S秃T秉B秋Q种Z秐Y科K秒M秘M秦Q秧Y秩Z积J称C移Y稀X程C稍S税S稔R稚Z稞K稣S稳W稷J" +
        "稻D稼J穂S穆M穎Y穗S穴X穷Q穹Q空K穿C突T窄Z窈Y窗C窝W窦D立L竑H站Z竜L竞J竟J章Z竣J童T竦S竭J端D竹Z竺Z竾C竿G笃D笋S笑X笔B笙S笛D笠L符F笨B第D笺J笼L等D筋J筎R筏F筑Z" +
        "筒T答D策C筝Z筠Y筱X筷K签Q简J箐Q算S箜K管G箫X箬R箭J箱X篁H篇P篠X篮L篱L簌S簿B籁L米M类L籽Z粉F粑B粒L粗C粘Z粟S粤Y粥Z粮L粱L粲C粹C粽Z精J糊H糕G糖T糙C糜M糯N系X紀J" +
        "紅H純C紗S紘H素S索S紧J紫Z細X結J絔B絮X綾L緑L緒X繁F繆M織Z纠J红H纣Z纤X约Y级J纪J纫R纬W纭Y纮H纯C纱S纲G纳N纵Z纶L纷F纸Z纹W纽N纾S线X练L组Z绅S细X织Z终Z绊B绍S绎Y" +
        "经J绒R结J绕R绘H给G绚X绛J络L绝J统T绣X继J绪X绫L续X绮Q绯F绰C绳S维W绵M绸C绽Z绾W绿L缃X缇T缈M缓H缔D缕L编B缘Y缙J缝F缤B缦M缨Y缪M缶F缸G缺Q罄Q罐G网W罕H罗L罡G罪Z" +
        "置Z羁J羅L羊Y羌Q美M羔G羚L羞X羡X群Q義Y羯J羲X羽Y羿Y翀C翁W翅C翊Y翌Y翎L翔X翕X翘Q翚H翟D翠C翦J翩P翰H翱A翻F翼Y翾X耀Y老L考K者Z而E耐N耕G耗H耘Y耳E耶Y耿G聂N聃D聆L" +
        "职Z联L聖S聚J聪C聲S聿Y肃S肆S肇Z肉R肌J肖X肚D肝G肠C股G肤F肥F肩J肯K育Y肸X肺F肿Z胁X胆D背B胎T胖P胜S胞B胡H胤Y胥X胧L胭Y胶J胺A能N脆C脇X脉M脊J脏Z脑N脖B脚J脩X脱T" +
        "脸L腊L腐F腔Q腩N腰Y腹F腾T腿T膀B膏G臂B臆Y臣C臧Z自Z臭C至Z致Z臻Z舅J舌S舍S舒S舜S舞W舟Z航H舫F般B舰J舸G船C艇T良L色S艳Y艺Y艾A节J芃P芊Q芋Y芍S芒M芙F芜W芝Z芠W芣F" +
        "芥J芦L芪Q芫Y芬F芭B芮R芯X花H芳F芷Z芸Y芹Q芽Y芾F苇W苌C苍C苏S苑Y苒R苓L苔T苗M苛K苞B苟G苡Y若R苦K英Y苳D苹P茁Z茂M范F茄J茅M茉M茏L茕Q茗M茜Q茨C茫M茱Z茴H茵Y茶C茸R" +
        "茹R荀X荃Q荆J草C荏R荐J荑T荒H荔L荚J荞Q荟H荡D荣R荥X荧Y荨X荪S荫Y荭H药Y荳D荷H荻D荼T莀C莆P莉L莊Z莎S莓M莘S莜Y莞G莤S莨L莫M莱L莲L莳S莴W莹Y莺Y莽M菀W菁J菅J菇G菊J" +
        "菌J菏H菓G菘S菜C菟T菠B菡H菩P華H菱L菲F萁Q萃C萄T萋Q萌M萍P萏D萘N萝L萤Y营Y萦Y萧X萨S萩Q萬W萱X落L葆B葉Y葑F葛G葡P董D葩P葫H葬Z葭J葱C葳W葵K葶T蒂D蒋J蒙M蒜S蒨Q蒲P" +
        "蒸Z蒹J蒽E蒿H蓁Z蓉R蓓B蓝L蓠L蓥Y蓦M蓬P蔓M蔚W蔡C蔣J蔷Q蔺L蔻K蕉J蕊R蕙H蕤R蕥Y蕴Y蕾L薀Y薄B薇W薏Y薛X薜B薪X薫X薯S薰X藍L藏C藜L藤T藻Z蘅H蘇S蘑M蘭L虍H虎H虔Q虚X虞Y" +
        "虢G虫C虹H虾X蚁Y蚂M蚊W蚕C蚝H蛇S蛋D蛐Q蛙W蛛Z蛟J蛮M蛳S蛹Y蛾E蜀S蜂F蜉F蜓T蜗W蜘Z蜜M蜡L蜢M蜥X蜴Y蜷Q蜻Q蝇Y蝈G蝉C蝌K蝎X蝠F蝴H蝶D螂L螃P融R螺L蟑Z蟹X蟾C蠢C血X行X" +
        "衍Y衔X街J衡H衣Y补B表B衫S衿J袁Y袂M袄A袅N袈J袋D袍P袖X被B袭X裁C裂L装Z裔Y裕Y裘Q裙Q裤K裳S裴P裸L褐H褚C褶Z襄X西X要Y覃T覆F见J观G规G觅M视S览L觉J觊J角J觞S解J触C" +
        "言Y訪F訫X訾Z詩S詹Z誉Y誓S諏Z諾N謙Q譜P警J计J认R讨T让R训X议Y讯X记J讲J讴O许X论L设S访F证Z评P识S诉S词C诏Z译Y诒Y试S诗S诚C诛Z话H诞D诡G诣Y该G诩X语Y误W诱Y说S诶E" +
        "请Q诸Z诹Z诺N读D课K谁S调D谅L谆Z谈T谊Y谋M谌C谎H谏J谐X谕Y谙A谚Y谜M谟M谢X谣Y谦Q谧M谨J谭T谯Q谱P谷G豆D豌W豚T象X豪H豫Y豹B貂D貅X貉H貌M財C賀H贇Y贝B贞Z负F贠Y贡G" +
        "财C责Z贤X败B货H质Z贪T贯G贰E贱J贲B贴T贵G贸M费F贺H贻Y贼Z贾J资Z赋F赌D赏S赐C赖L赛S赞Z赟Y赢Y赤C赫H赭Z走Z赴F赵Z赶G起Q超C越Y趣Q足Z趴P趸D跃Y跎T跑P距J跟G跨K路L" +
        "跳T跹X踏T踢T踩C踪Z踹C蹄T蹇J蹊Q蹦B躁Z身S躺T車C軒X輔F车C轨G轩X转Z轮L软R轰H轲K轶Y轻Q轼S载Z较J辅F辈B辉H辑J输S辕Y辙Z辛X辜G辞C辣L辩B辫B辰C边B辻S辽L达D迁Q迅X" +
        "过G迈M迎Y运Y近J返F还H这Z进J远Y连L迟C迥J迦J迩E迪D述S迷M迹J追Z退T送S适S逃T逅H逆N选X逊X逍X透T逐Z递D途T逗D通T逝S逞C速S造Z逢F逯L逵K逸Y逻L逼B逾Y遂S遇Y遍B遐X" +
        "道D達D遗Y遥Y遨A遮Z邀Y邂X邈M邑Y邓D邕Y邝K邢X那N邦B邪X邬W邮Y邰T邱Q邵S邸D邹Z邺Y邻L郁Y郅Z郇H郎L郑Z郗X郜G郝H郞L郡J郦L郧Y部B郭G都D鄂E鄢Y酉Y酌Z配P酒J酣H酥S酩M" +
        "酪L酱J酵J酶M酷K酸S酿N醇C醉Z醋C醒X醺X采C釉Y释S里L重Z野Y量L金J釘D釜F釨Z鈴L鉴J銮L鋆Y錡Q錵H鎏L鎖S鐘Z鑫X钇Y针Z钉D钊Z钒F钓D钙G钛T钟Z钢G钤Q钥Y钦Q钧J钩G钫F钮N" +
        "钰Y钱Q钲Z钳Q钶K钺Y钻Z钿D铁T铂B铃L铄S铅Q铉X铎D铖C铛D铜T铝L铠K铥D铧H铨Q铭M铮Z铱Y铲C银Y铷R铸Z铺P铿K销X锁S锅G锋F锌X锏J锐R锘N错C锚M锜Q锟K锡X锣L锤C锦J键J锰M" +
        "锴K锵Q锶S镁M镇Z镈B镌J镐G镒Y镓J镔B镕R镜J镝D镫D镭L镱Y長Z长Z门M闪S闫Y闭B问W闯C闰R闲X闳H间J闵M闷M闹N闺G闻W闽M阁G阅Y阎Y阑L阔K阕Q阙Q阚H阜F队D阡Q阪B阮R防F阳Y" +
        "阴Y阵Z阶J阿A陀T际J陆L陇L陈C陌M降J限X陕S院Y除C险X陳C陵L陶T陷X陽Y隅Y隆L隈W隊D隋S階J随S隐Y隔G障Z隶L隼S隽J难N雀Q雁Y雄X雅Y集J雍Y雎J雏C雒L雕D離L雨Y雪X雯W雲Y" +
        "雳L零L雷L電D雾W霁J霄X霆T震Z霈P霉M霍H霏F霓N霖L霜S霞X霭A露L霸B霹P霾M靈L青Q靓J靖J静J靛D非F靠K靡M面M革G靳J鞅Y鞋X鞍A鞠J韦W韩H韫Y韬T韭J音Y韵Y韶S順S頔D頭T顏Y" +
        "页Y顶D项X顺S须X顽W顾G顿D颀Q颂S预Y领L颇P颉J颍Y颐Y频P颖Y颗K题T颜Y额E颠D颢H風F风F飏Y飒S飘P飙B飚B飛F飞F食S餐C饥J饭F饮Y饱B饲S饶R饺J饼B饿E馆G馋C馍M馒M首S香X" +
        "馥F馨X馬M马M驭Y驰C驴L驹J驼T驾J驿Y骁X骄J骅H骆L骇H骊L骋C验Y骏J骐Q骑Q骚S骛W骞Q骡L骢C骥J骨G高G鬼G魁K魂H魄P魅M魏W魔M魚Y鮑B鱼Y鱿Y鲁L鲇N鲍B鲜X鲤L鲨S鲲K鲷D鲸J" +
        "鳄E鳗M鳞L鳳F鳴M鸟N鸠J鸡J鸢Y鸣M鸥O鸦Y鸩Z鸭Y鸯Y鸳Y鸽G鸾L鸿H鹂L鹃J鹅E鹊Q鹏P鹤H鹫J鹭L鹰Y鹿L麋M麒Q麓L麗L麟L麦M麻M黁N黃H黄H黍S黎L黏N黑H黒H黔Q默M黛D鼎D鼓G鼠S" +
        "鼻B齐Q齿C龄L龍L龘D龙L龚G龟G"

    private val MAP: Map<Char, Char> by lazy {
        val m = HashMap<Char, Char>(DATA.length / 2)
        var i = 0
        while (i + 1 < DATA.length) {
            m[DATA[i]] = DATA[i + 1]
            i += 2
        }
        m
    }

    /** 生成首字母串：汉字取拼音首字母，英文字母/数字保留并转大写，其余忽略。 */
    fun initials(text: String): String = buildString {
        for (ch in text) {
            when (ch) {
                in 'A'..'Z', in '0'..'9' -> append(ch)
                in 'a'..'z' -> append(ch.uppercaseChar())
                else -> MAP[ch]?.let { append(it) }
            }
        }
    }
}
