// Демо-данные. Этот файл (src/demo/assets) есть в «ARGEDA Тест» и, на время тестирования,
// в обычной ARGEDA (demoInLive в app/build.gradle). Всё здесь выдумано для проверки приложения командой:
// товары, цены, отзывы, услуги, квартиры и гостиницы ненастоящие, заказы никуда не уходят.
// Отвечает так же, как сервер argeda.ru/api/app/v1 (см. docs/app-api-v1.md), плюс новые разделы:
// /services, /realty, /hotels. Заказы, записи и брони хранятся только на телефоне.
(function () {
  'use strict';
  const IMG = n => 'img/demo/' + n + '.jpg';
  const NOW = () => new Date().toISOString();
  const DB_KEY = 'argeda.demo.v1';
  const db = (() => { try { return JSON.parse(localStorage.getItem(DB_KEY)) || {}; } catch (e) { return {}; } })();
  db.orders = db.orders || []; db.bookings = db.bookings || []; db.fav = db.fav || []; db.cart = db.cart || []; db.n = db.n || 100;
  const saveDb = () => { try { localStorage.setItem(DB_KEY, JSON.stringify(db)); } catch (e) { /* без хранилища */ } };

  const ARGEDA = { id: 'argeda', name: 'ARGEDA' };
  const S1 = { id: 'demo-el', name: 'Электроника+ (демо)' };
  const S2 = { id: 'demo-farm', name: 'Фермерская лавка (демо)' };
  const S3 = { id: 'demo-bake', name: 'Пекарня у дома (демо)' };

  // ---------- Разделы ----------
  const CATS = [
    ['el', 'Электроника', null], ['el-ph', 'Смартфоны и часы', 'el'], ['el-au', 'Наушники и колонки', 'el'], ['el-net', 'Сеть и умный дом', 'el'],
    ['tv', 'ТВ и антенны', null], ['tv-ant', 'Антенны', 'tv'], ['tv-box', 'Приставки и пульты', 'tv'],
    ['pt', 'Запчасти для телефонов', null], ['pt-bat', 'Аккумуляторы', 'pt'], ['pt-dsp', 'Дисплеи', 'pt'],
    ['ac', 'Аксессуары', null], ['ac-chg', 'Зарядки и кабели', 'ac'], ['ac-cs', 'Чехлы и стёкла', 'ac'],
    ['hm', 'Для дома', null],
    ['fd', 'Продукты питания', null], ['fd-fv', 'Фрукты и овощи', 'fd'], ['fd-ml', 'Молоко, сыр, яйца', 'fd'], ['fd-br', 'Хлеб и выпечка', 'fd'],
    ['fd-tc', 'Чай и кофе', 'fd'], ['fd-sw', 'Сладости и напитки', 'fd'],
  ].map(([id, name, parent_id]) => ({ id, slug: id, name, parent_id, count: 0 }));

  // ---------- Товары ----------
  // [id, название, цена, старая цена, картинка, раздел, продавец, Express, бренд, рейтинг, оценок, под заказ (дней), услуга установки, подходит к]
  const RAW = [
    ['d-ph1', 'Смартфон Nova X 8/256 ГБ, чёрный', 21990, 25990, 'g-phone', 'el-ph', S1, true, 'Nova', 4.7, 128],
    ['d-ph2', 'Смартфон Nova Lite 4/128 ГБ', 11490, null, 'g-phone', 'el-ph', S1, false, 'Nova', 4.5, 64, 2],
    ['d-wt1', 'Умные часы Pulse 2, пульсометр и NFC', 4990, 6490, 'g-watch', 'el-ph', S1, true, 'Pulse', 4.6, 89],
    ['d-ea1', 'Беспроводные наушники AirTone Pro с шумоподавлением', 3490, 4990, 'g-earbuds', 'el-au', S1, true, 'AirTone', 4.8, 342],
    ['d-ea2', 'Наушники AirTone Mini', 1590, null, 'g-earbuds', 'el-au', S1, false, 'AirTone', 4.4, 51],
    ['d-sp1', 'Колонка Bluetooth BoomCube 10 Вт, синяя', 2290, 2790, 'g-speaker', 'el-au', S1, true, 'BoomCube', 4.6, 77],
    ['d-pb1', 'Внешний аккумулятор 20 000 мА·ч, USB-C 22,5 Вт', 1890, 2390, 'g-powerbank', 'el-ph', ARGEDA, true, 'VoltMax', 4.7, 203],
    ['d-rt1', 'Роутер Wi-Fi 6 двухдиапазонный, 4 антенны', 3990, null, 'g-router', 'el-net', S1, false, 'NetLink', 4.5, 46],
    ['d-cm1', 'Камера Wi-Fi уличная 2К с ночной съёмкой', 3290, 3990, 'g-camera', 'el-net', ARGEDA, true, 'SafeEye', 4.6, 58, 0, 'sv-cctv'],
    ['d-an1', 'Антенна комнатная для цифрового ТВ DVB-T2', 990, 1290, 'g-antenna', 'tv-ant', ARGEDA, true, 'ТелеСигнал', 4.4, 312, 0, 'sv-ant'],
    ['d-an2', 'Антенна комнатная активная с усилителем', 1490, null, 'g-antenna', 'tv-ant', ARGEDA, true, 'ТелеСигнал', 4.5, 96, 0, 'sv-ant'],
    ['d-ds1', 'Комплект спутникового ТВ: тарелка 60 см и конвертер', 3990, 4590, 'g-dish', 'tv-ant', ARGEDA, false, 'SkyLine', 4.6, 41, 3, 'sv-dish'],
    ['d-tb1', 'Приставка цифрового ТВ DVB-T2 с пультом', 1290, 1590, 'g-tuner', 'tv-box', ARGEDA, true, 'ТелеСигнал', 4.5, 487, 0, 'sv-tvset'],
    ['d-rm1', 'Пульт универсальный для телевизоров', 490, null, 'g-remote', 'tv-box', ARGEDA, true, 'ПультМастер', 4.3, 1210],
    ['d-rm2', 'Пульт для Samsung Smart TV', 690, 790, 'g-remote', 'tv-box', ARGEDA, true, 'ПультМастер', 4.6, 534],
    ['d-rm3', 'Пульт для LG с голосовым поиском', 1190, null, 'g-remote', 'tv-box', ARGEDA, false, 'ПультМастер', 4.4, 118, 2],
    ['d-bt1', 'Аккумулятор для Samsung Galaxy A12', 790, 990, 'g-battery', 'pt-bat', ARGEDA, true, 'PowerCell', 4.6, 87, 0, 'rs-bat', ['Samsung Galaxy A12', 'Samsung Galaxy A02s']],
    ['d-bt2', 'Аккумулятор для iPhone 11', 1290, null, 'g-battery', 'pt-bat', ARGEDA, true, 'PowerCell', 4.7, 142, 0, 'rs-bat', ['iPhone 11']],
    ['d-bt3', 'Аккумулятор для Xiaomi Redmi Note 10', 890, null, 'g-battery', 'pt-bat', ARGEDA, false, 'PowerCell', 4.5, 63, 2, 'rs-bat', ['Redmi Note 10', 'Redmi Note 10S']],
    ['d-dp1', 'Дисплей для Samsung Galaxy A12 в сборе', 2490, 2990, 'g-display', 'pt-dsp', ARGEDA, true, 'ScreenPro', 4.5, 54, 0, 'rs-scr', ['Samsung Galaxy A12']],
    ['d-dp2', 'Дисплей для iPhone 11 (оригинальное качество)', 4990, null, 'g-display', 'pt-dsp', ARGEDA, false, 'ScreenPro', 4.6, 38, 2, 'rs-scr', ['iPhone 11']],
    ['d-dp3', 'Дисплей для Honor 50 с рамкой', 3990, 4490, 'g-display', 'pt-dsp', ARGEDA, false, 'ScreenPro', 4.4, 17, 3, 'rs-scr', ['Honor 50']],
    ['d-ch1', 'Сетевая зарядка USB-C 65 Вт, быстрая', 1490, 1990, 'g-charger', 'ac-chg', ARGEDA, true, 'VoltMax', 4.8, 421],
    ['d-ch2', 'Зарядка USB-C 20 Вт', 690, null, 'g-charger', 'ac-chg', ARGEDA, true, 'VoltMax', 4.6, 988],
    ['d-cb1', 'Кабель USB-C — USB-C в оплётке, 1 м', 390, 490, 'g-cable', 'ac-chg', ARGEDA, true, 'VoltMax', 4.7, 1530],
    ['d-cb2', 'Кабель USB-C — USB-C 2 м, 100 Вт', 690, null, 'g-cable', 'ac-chg', ARGEDA, true, 'VoltMax', 4.6, 402],
    ['d-cs1', 'Чехол прозрачный для Samsung Galaxy A12', 290, null, 'g-case', 'ac-cs', ARGEDA, true, 'ClearFit', 4.5, 678, 0, null, ['Samsung Galaxy A12']],
    ['d-cs2', 'Чехол прозрачный для iPhone 11', 390, 490, 'g-case', 'ac-cs', ARGEDA, true, 'ClearFit', 4.6, 811, 0, null, ['iPhone 11']],
    ['d-gl1', 'Защитное стекло для Samsung Galaxy A12', 290, 390, 'g-glass', 'ac-cs', ARGEDA, true, 'ClearFit', 4.5, 1120, 0, 'sv-glass', ['Samsung Galaxy A12']],
    ['d-gl2', 'Защитное стекло для iPhone 11', 390, null, 'g-glass', 'ac-cs', ARGEDA, true, 'ClearFit', 4.7, 1460, 0, 'sv-glass', ['iPhone 11']],
    ['d-kt1', 'Электрочайник 1,7 л, сталь', 2190, 2690, 'g-kettle', 'hm', S1, true, 'HomeLine', 4.6, 233],
    ['d-lm1', 'Лампа настольная светодиодная с гибкой ножкой', 1690, null, 'g-lamp', 'hm', S1, false, 'HomeLine', 4.5, 92],
    // Продукты — все с доставкой ARGEDA Express
    ['f-ap1', 'Яблоки красные, 1 кг', 169, 199, 'f-apples', 'fd-fv', S2, true, '', 4.7, 88],
    ['f-ap2', 'Яблоки зелёные Гренни, 1 кг', 189, null, 'f-apples', 'fd-fv', S2, true, '', 4.6, 41],
    ['f-bn1', 'Бананы, 1 кг', 139, null, 'f-bananas', 'fd-fv', S2, true, '', 4.8, 156],
    ['f-vg1', 'Томаты и огурцы, набор для салата 1 кг', 259, 299, 'f-veg', 'fd-fv', S2, true, '', 4.6, 72],
    ['f-ml1', 'Молоко фермерское 3,2%, 1 л', 119, null, 'f-milk', 'fd-ml', S2, true, '', 4.9, 203],
    ['f-tv1', 'Творог 9%, 400 г', 219, 249, 'f-cottage', 'fd-ml', S2, true, '', 4.7, 97],
    ['f-cz1', 'Сыр полутвёрдый, 300 г', 349, null, 'f-cheese', 'fd-ml', S2, true, '', 4.6, 64],
    ['f-eg1', 'Яйца куриные С1, 10 шт.', 129, null, 'f-eggs', 'fd-ml', S2, true, '', 4.8, 311],
    ['f-br1', 'Хлеб ржаной нарезной', 69, null, 'f-bread', 'fd-br', S3, true, '', 4.7, 140],
    ['f-cr1', 'Круассаны сливочные, 3 шт.', 189, 229, 'f-croissant', 'fd-br', S3, true, '', 4.8, 121],
    ['f-te1', 'Чай чёрный листовой, 200 г', 299, null, 'f-tea', 'fd-tc', S2, true, '', 4.6, 58],
    ['f-cf1', 'Кофе в зёрнах, 1 кг', 1290, 1490, 'f-coffee', 'fd-tc', S2, true, '', 4.7, 176],
    ['f-js1', 'Сок апельсиновый свежевыжатый, 1 л', 299, null, 'f-juice', 'fd-sw', S2, true, '', 4.8, 83],
    ['f-ch1', 'Шоколад горький 70%, 100 г', 149, 179, 'f-choco', 'fd-sw', S3, true, '', 4.7, 245],
  ];
  const ATTR = {
    'el-ph': [['Экран', '6,5"'], ['Память', 'см. название'], ['Гарантия', '1 год']],
    'el-au': [['Подключение', 'Bluetooth 5.3'], ['Работа без подзарядки', 'до 6 ч'], ['Гарантия', '1 год']],
    'el-net': [['Подключение', 'Wi-Fi 2,4/5 ГГц'], ['Гарантия', '1 год']],
    'tv-ant': [['Стандарт', 'DVB-T2'], ['Дальность приёма', 'до 30 км'], ['Гарантия', '6 мес.']],
    'tv-box': [['Стандарт', 'DVB-T2'], ['Батарейки', 'AAA, 2 шт.'], ['Гарантия', '6 мес.']],
    'pt-bat': [['Ёмкость', '4000–5000 мА·ч'], ['Тип', 'Li-Pol'], ['Гарантия', '6 мес.']],
    'pt-dsp': [['Тип', 'IPS / OLED'], ['Комплект', 'Дисплей с тачскрином'], ['Гарантия', '3 мес.']],
    'ac-chg': [['Разъём', 'USB-C'], ['Гарантия', '6 мес.']],
    'ac-cs': [['Материал', 'Силикон / закалённое стекло']],
    hm: [['Гарантия', '1 год']],
  };
  const DESC = {
    el: 'Демо-товар для проверки приложения. Современное устройство на каждый день: быстрое, лёгкое, с хорошей автономностью. Цена, характеристики и отзывы — выдуманные.',
    tv: 'Демо-товар. Подходит для приёма бесплатных цифровых каналов в Пушкино и области. Мастер ARGEDA может приехать и всё настроить.',
    pt: 'Демо-запчасть. Новая деталь, проверена перед продажей. Установка в мастерской ARGEDA — от 30 минут, пока вы ждёте.',
    ac: 'Демо-аксессуар. Надёжный и недорогой — то, что нужно телефону каждый день.',
    hm: 'Демо-товар для дома. Простой, надёжный, с гарантией.',
    fd: 'Демо-продукт. Привезём с ARGEDA Express за 1–2 часа или заберите в пункте. Срок годности и состав — на упаковке (в демо выдуманы).',
  };
  const rootOf = cid => { const c = CATS.find(x => x.id === cid); return c && c.parent_id ? c.parent_id : cid; };
  const PRODUCTS = RAW.map(([id, name, price, old, im, cat, seller, express, brand, rv, rc, pre, inst, fits]) => {
    const root = rootOf(cat);
    return {
      id, slug: id, name, price, old_price: old || null, image: IMG(im), images: [IMG(im)],
      in_stock: true, availability: pre ? 'preorder' : 'today', preorder_days: pre || null,
      category_id: cat, seller, brand: brand || '', express: !!express && !pre, install_service_id: inst || null,
      rating: { value: rv, count: rc }, fits: fits || [], demo: true,
      description: DESC[root] || DESC.el,
      attributes: (brand ? [{ name: 'Бренд', value: brand + ' (демо)' }] : []).concat((ATTR[cat] || ATTR[root] || []).map(([n, v]) => ({ name: n, value: v }))),
      updated_at: NOW(),
    };
  });
  PRODUCTS.forEach(p => { CATS.forEach(c => { if (c.id === p.category_id || c.id === rootOf(p.category_id)) c.count++; }); });
  const byId = id => PRODUCTS.find(p => p.id === id);
  const short = p => { const x = Object.assign({}, p); delete x.description; delete x.attributes; delete x.images; return x; };

  // ---------- Услуги ----------
  // Ремонт телефонов в мастерской (экран «Ремонт»)
  const REPAIR = [
    ['rs-scr', 'screen', 'Замена дисплея', 1500, '40–60 минут'], ['rs-glass', 'screen', 'Замена стекла камеры', 900, '30 минут'],
    ['rs-bat', 'battery', 'Замена аккумулятора', 900, '30–40 минут'], ['rs-port', 'port', 'Замена разъёма зарядки', 1200, '1 час'],
    ['rs-water', 'water', 'Чистка после воды', 1500, '1–2 дня'], ['rs-cam', 'camera', 'Замена камеры', 1800, '1 час'],
    ['rs-diag', 'other', 'Диагностика', 0, '20 минут'], ['rs-soft', 'other', 'Прошивка и настройка', 900, '1 час'],
  ].map(([id, problem, name, price_from, duration]) => ({ id, problem, name, price_from, duration }));
  // Все услуги ARGEDA: направления и услуги (выезд мастера, мастерская)
  const DIRS = [
    { id: 'phones', name: 'Ремонт телефонов', icon: 'phone-dev', image: IMG('s-phone'), text: 'В мастерской, пока вы ждёте' },
    { id: 'tv', name: 'Антенны и ТВ', icon: 'dish', image: IMG('s-antenna'), text: 'Установка и настройка' },
    { id: 'security', name: 'Камеры и домофоны', icon: 'camera', image: IMG('s-cctv'), text: 'Монтаж под ключ' },
    { id: 'pc', name: 'Компьютерная помощь', icon: 'card', image: IMG('s-pc'), text: 'Ремонт, чистка, Wi-Fi' },
    { id: 'appliance', name: 'Ремонт техники', icon: 'wrench', image: IMG('s-washer'), text: 'Стиральные, холодильники' },
    { id: 'home', name: 'Мастер на час', icon: 'home', image: IMG('s-master'), text: 'Повесить, собрать, починить' },
    { id: 'clean', name: 'Уборка', icon: 'drop', image: IMG('s-clean'), text: 'Квартиры и офисы' },
  ];
  const SVC = [
    ['sv-scr', 'phones', 'Замена дисплея телефона', 1500, '40–60 минут', 'workshop', 's-phone', 'screen'],
    ['sv-bat', 'phones', 'Замена аккумулятора телефона', 900, '30–40 минут', 'workshop', 's-phone', 'battery'],
    ['sv-glass', 'phones', 'Наклейка защитного стекла', 200, '10 минут', 'workshop', 's-phone', 'other'],
    ['sv-ant', 'tv', 'Установка эфирной антенны', 2500, '1–2 часа', 'onsite', 's-antenna'],
    ['sv-dish', 'tv', 'Установка спутниковой тарелки', 4500, '2–3 часа', 'onsite', 's-dish'],
    ['sv-tvset', 'tv', 'Настройка цифрового ТВ и приставки', 900, '30–60 минут', 'onsite', 's-antenna'],
    ['sv-wall', 'tv', 'Повесить телевизор на стену', 1900, '1 час', 'onsite', 's-master'],
    ['sv-cctv', 'security', 'Установка камеры видеонаблюдения', 3500, '2–3 часа', 'onsite', 's-cctv'],
    ['sv-intercom', 'security', 'Установка видеодомофона', 3900, '2 часа', 'onsite', 's-intercom'],
    ['sv-pc', 'pc', 'Чистка и ремонт компьютера', 1500, '1 день', 'both', 's-pc'],
    ['sv-wifi', 'pc', 'Настройка роутера и Wi-Fi', 900, '1 час', 'onsite', 's-pc'],
    ['sv-washer', 'appliance', 'Ремонт стиральной машины', 1200, 'от 1 часа', 'onsite', 's-washer'],
    ['sv-fridge', 'appliance', 'Ремонт холодильника', 1500, 'от 1 часа', 'onsite', 's-washer'],
    ['sv-hour', 'home', 'Мастер на час', 1500, '1 час', 'onsite', 's-master'],
    ['sv-furn', 'home', 'Сборка мебели', 2000, '2–4 часа', 'onsite', 's-master'],
    ['sv-clean', 'clean', 'Генеральная уборка квартиры', 4900, '4–6 часов', 'onsite', 's-clean'],
    ['sv-clean2', 'clean', 'Поддерживающая уборка', 2900, '2–3 часа', 'onsite', 's-clean'],
  ].map(([id, dir, name, price_from, duration, type, im, problem]) => {
    const d = DIRS.find(x => x.id === dir);
    return { id, dir, name, direction: d.name, price_from, duration, type, image: IMG(im), problem: problem || '', needs_model: dir === 'phones',
      rating: { value: 4.8, count: 20 + name.length * 3 }, demo: true,
      description: 'Демо-услуга. Мастер ARGEDA приедет в удобное время, назовёт точную цену до начала работ. Гарантия на работу. Цены выдуманы.' };
  });
  DIRS.forEach(d => { d.count = SVC.filter(s => s.dir === d.id).length; });

  // ---------- Недвижимость ----------
  const REALTY = [
    { id: 're1', deal: 'sale', kind: 'Квартира', title: '2-комн. квартира, 54 м²', price: 7900000, rooms: 2, area: 54, floor: '7/17', address: 'Пушкино, мкр. Серебрянка, 48', images: ['r-flat1', 'r-kitchen'], metro: '10 мин до станции Пушкино' },
    { id: 're2', deal: 'sale', kind: 'Квартира', title: 'Студия, 26 м², новостройка', price: 4350000, rooms: 0, area: 26, floor: '12/25', address: 'Пушкино, ЖК «Сосновый» (демо)', images: ['r-studio', 'r-newbuild'], metro: 'Сдача в 2027' },
    { id: 're3', deal: 'sale', kind: 'Дом', title: 'Дом 140 м² на участке 8 соток', price: 12500000, rooms: 4, area: 140, floor: '2 этажа', address: 'Пушкинский округ, д. Новая (демо)', images: ['r-house'], metro: '15 мин на машине до Пушкино' },
    { id: 're4', deal: 'rent', kind: 'Квартира', title: '1-комн. квартира, 38 м²', price: 32000, rooms: 1, area: 38, floor: '4/9', address: 'Пушкино, ул. Лермонтова', images: ['r-kitchen', 'r-flat1'], metro: 'Можно с детьми' },
    { id: 're5', deal: 'rent', kind: 'Квартира', title: 'Студия, 24 м²', price: 24000, rooms: 0, area: 24, floor: '3/5', address: 'Пушкино, Московский пр-т', images: ['r-studio'], metro: 'Без животных' },
    { id: 're6', deal: 'rent', kind: 'Коммерция', title: 'Офис 45 м², первая линия', price: 55000, rooms: 2, area: 45, floor: '1/5', address: 'Пушкино, Вокзальная ул.', images: ['r-office'], metro: 'Отдельный вход' },
  ].map(r => Object.assign(r, { image: IMG(r.images[0]), images: r.images.map(IMG), demo: true, agent: 'Демо-агентство «Дом у дома»',
    description: 'Демо-объявление для проверки приложения: такого объекта нет. ' + (r.deal === 'rent' ? 'Сдаётся на длительный срок, залог и комиссия — по договорённости.' : 'Чистая продажа, документы готовы, возможна ипотека.'),
    params: [['Тип', r.kind], ['Площадь', r.area + ' м²'], ['Комнат', r.rooms ? String(r.rooms) : 'студия'], ['Этаж', r.floor], ['Дополнительно', r.metro]] }));

  // ---------- Гостиницы ----------
  const HOTELS = [
    { id: 'ht1', name: 'Отель «Пушкино Парк» (демо)', stars: 4, price_from: 4900, address: 'Пушкино, ул. Тургенева', images: ['h-hotel', 'h-room'], rating: 4.7, reviews: 312, amen: ['Wi-Fi', 'Завтрак', 'Парковка', 'Ресторан'] },
    { id: 'ht2', name: 'Мини-отель «Уют» (демо)', stars: 2, price_from: 2500, address: 'Пушкино, Московский пр-т', images: ['h-mini'], rating: 4.4, reviews: 128, amen: ['Wi-Fi', 'Кухня', 'Парковка'] },
    { id: 'ht3', name: 'Загородный клуб «Сосны у озера» (демо)', stars: 4, price_from: 7900, address: 'Пушкинский округ, Тишково', images: ['h-resort', 'h-room'], rating: 4.8, reviews: 540, amen: ['Wi-Fi', 'Завтрак', 'Баня', 'Озеро', 'Парковка'] },
    { id: 'ht4', name: 'Апарт-отель «Центральный» (демо)', stars: 3, price_from: 3900, address: 'Пушкино, Вокзальная ул.', images: ['h-apart', 'h-mini'], rating: 4.5, reviews: 207, amen: ['Wi-Fi', 'Кухня', 'Стиральная машина'] },
    { id: 'ht5', name: 'Гостиница «Ярославская» (демо)', stars: 3, price_from: 3200, address: 'Пушкино, Ярославское ш.', images: ['h-room', 'h-hotel'], rating: 4.3, reviews: 96, amen: ['Wi-Fi', 'Парковка', 'Трансфер'] },
  ].map(h => Object.assign(h, { image: IMG(h.images[0]), images: h.images.map(IMG), demo: true,
    description: 'Демо-гостиница для проверки приложения: такой гостиницы нет, цены и отзывы выдуманы. Заселение с 14:00, выезд до 12:00.',
    rooms: [
      { id: 'std', name: 'Стандарт, 2 гостя', price: h.price_from, guests: 2, image: IMG(h.images[h.images.length - 1]) },
      { id: 'cmf', name: 'Комфорт, 2 гостя + ребёнок', price: Math.round(h.price_from * 1.35 / 100) * 100, guests: 3, image: IMG(h.images[0]) },
      { id: 'fam', name: 'Семейный, до 4 гостей', price: Math.round(h.price_from * 1.8 / 100) * 100, guests: 4, image: IMG(h.images[0]) },
    ] }));

  // ---------- Отзывы (демо) ----------
  const REV_TEXTS = [
    [5, 'Всё отлично, пришло быстро, работает как надо.'], [5, 'Забрал в пункте на следующий день, упаковано хорошо.'],
    [4, 'Хорошо за свои деньги. Немного дольше ждал, чем думал.'], [5, 'Мастер всё объяснил и проверил при мне.'],
    [3, 'Нормально, но инструкция только на английском.'], [5, 'Беру уже второй раз, рекомендую.'],
  ];
  const reviews = id => REV_TEXTS.map(([v, t], i) => ({ id: id + '-r' + i, author: 'Демо-покупатель ' + (i + 1), rating: v, text: t + ' (демо-отзыв)', created_at: new Date(Date.now() - (i + 1) * 4 * 86400000).toISOString(), photos: [] }));

  // ---------- Заказы ----------
  const STEPS = ['Заказ принят', 'Подтверждён', 'Собираем', 'Готов к выдаче', 'Выдан'];
  const ST = ['new', 'confirmed', 'in_work', 'ready', 'done'];
  // Демо-заказ сам идёт по шагам: каждые 2 минуты следующий, «Готов к выдаче» — через 6 минут (для проверки QR и уведомлений)
  function orderNow(o) {
    if (o.status === 'cancelled') return o;
    const age = (Date.now() - new Date(o.created_at).getTime()) / 60000;
    const k = Math.min(3, Math.floor(age / 2));
    const status = ST[k];
    return Object.assign({}, o, { status, status_text: undefined, pickup_code: k >= 3 ? o.code : null,
      steps: STEPS.slice(0, 4).map((t, i) => ({ title: t, at: i <= k ? new Date(new Date(o.created_at).getTime() + i * 120000).toISOString() : null, done: i <= k })) });
  }
  function quote(body) {
    const lines = [], warnings = [];
    (body.lines || []).forEach(l => {
      const p = byId(l.product_id);
      if (!p) { warnings.push({ product_id: l.product_id, code: 'not_found', message: 'Товара больше нет (демо)' }); return; }
      const qty = Math.max(1, l.qty || 1);
      lines.push({ product_id: p.id, name: p.name, image: p.image, qty, price: p.price, old_price: p.old_price, sum: p.price * qty, availability: p.availability });
    });
    const services = (body.services || []).map(s => { const x = REPAIR.concat(SVC).find(y => y.id === s.service_id); return x ? { service_id: x.id, name: x.name, price: x.price_from, for_product_id: s.for_product_id } : null; }).filter(Boolean);
    const goods = lines.reduce((s, l) => s + l.sum, 0), svc = services.reduce((s, l) => s + l.price, 0);
    const courier = body.delivery && body.delivery.type === 'courier';
    const dPrice = courier ? (goods >= 3000 ? 0 : 149) : 0;
    return { lines, services, warnings, totals: { goods, services: svc, delivery: dPrice, total: goods + svc + dPrice }, delivery: { type: courier ? 'courier' : 'pickup', price: dPrice } };
  }

  // ---------- Слоты мастерской ----------
  function slots(date) {
    const out = [], seed = date.split('-').reduce((a, b) => a + +b, 0);
    for (let h = 10; h < 20; h++) for (const m of ['00', '30']) { const t = (h < 10 ? '0' : '') + h + ':' + m; if ((h * 7 + (m === '30' ? 3 : 0) + seed) % 5 !== 0) out.push(t); }
    return out;
  }

  // ---------- Поиск ----------
  const norm = s => String(s || '').toLowerCase().replace(/ё/g, 'е');
  const words = q => norm(q).split(/[^a-zа-я0-9]+/).filter(w => w.length >= 2);
  const stem = w => w.length > 5 ? w.slice(0, w.length - 2) : w;
  function matches(text, q) {
    const ws = words(q); if (!ws.length) return true;
    const t = norm(text);
    return ws.every(w => t.includes(stem(w)));
  }
  const prodText = p => [p.name, p.brand, (CATS.find(c => c.id === p.category_id) || {}).name, (CATS.find(c => c.id === rootOf(p.category_id)) || {}).name, (p.fits || []).join(' '), p.express ? 'express экспресс' : ''].join(' ');

  function products(qs) {
    let list = PRODUCTS.slice();
    const cat = qs.get('category'), q = qs.get('q');
    if (cat) list = list.filter(p => p.category_id === cat || rootOf(p.category_id) === cat);
    if (q) list = list.filter(p => matches(prodText(p), q));
    if (qs.get('express') === '1') list = list.filter(p => p.express);
    if (qs.get('in_stock') === '1') list = list.filter(p => p.availability === 'today');
    const pmin = +qs.get('price_min') || 0, pmax = +qs.get('price_max') || 0;
    if (pmin) list = list.filter(p => p.price >= pmin);
    if (pmax) list = list.filter(p => p.price <= pmax);
    const brand = qs.get('brand'); if (brand) { const bs = brand.split(','); list = list.filter(p => bs.includes(p.brand)); }
    const sort = qs.get('sort') || 'popular';
    if (sort === 'price_asc') list.sort((a, b) => a.price - b.price);
    else if (sort === 'price_desc') list.sort((a, b) => b.price - a.price);
    else list.sort((a, b) => b.rating.count - a.rating.count);
    return list;
  }

  // ---------- Ответы «сервера» ----------
  class DemoError extends Error { constructor(status, code, message) { super(message); this.status = status; this.code = code; } }
  function route(method, path, body) {
    const u = new URL(path, 'https://demo.local/'), p = u.pathname, qs = u.searchParams;
    const seg = p.split('/').filter(Boolean).map(decodeURIComponent);
    if (p === '/config') {
      return { min_version: 1, phone: '+79939000077', demo: true,
        consent: { version: '2026-10-12', url: 'https://argeda.ru/privacy' },
        courier: { eta: 'Курьер сегодня, Express — за 1–2 часа (демо)' },
        features: { courier: true, filters: true, online_payment: false, services: true, food: true, express: true, realty: true, hotels: true } };
    }
    if (p === '/catalog/categories') return CATS;
    if (p === '/catalog/home') return { banners: [], in_stock_today: PRODUCTS.filter(x => x.availability === 'today' && !rootOf(x.category_id).startsWith('fd')).slice(0, 12).map(short) };
    if (p === '/catalog/facets') {
      const list = products(qs), m = {};
      list.forEach(x => { if (x.brand) m[x.brand] = (m[x.brand] || 0) + 1; });
      return { brands: Object.keys(m).map(name => ({ name, count: m[name] })).sort((a, b) => b.count - a.count) };
    }
    if (p === '/catalog/products') {
      const list = products(qs), page = +qs.get('page') || 1, limit = +qs.get('limit') || 40;
      return { items: list.slice((page - 1) * limit, page * limit).map(short), total: list.length, page };
    }
    if (seg[0] === 'catalog' && seg[1] === 'products' && seg[2]) {
      const x = byId(seg[2]);
      if (!x) throw new DemoError(404, 'not_found', 'Товар не найден');
      if (seg[3] === 'reviews') { const all = reviews(x.id), page = +qs.get('page') || 1; return { items: page === 1 ? all : [], total: all.length, has_more: false }; }
      return x;
    }
    if (p === '/search') {
      const q = qs.get('q') || '';
      const items = SVC.filter(s => matches(s.name + ' ' + s.direction, q));
      return { services: { items, total: items.length } };
    }
    if (p === '/services') return { directions: DIRS, items: SVC };
    if (p === '/repair/services') {
      const model = qs.get('model') || '';
      return { model: model || '', model_found: !!model, services: REPAIR };
    }
    if (p === '/repair/slots') return { date: qs.get('date'), slots: slots(qs.get('date') || '') };
    if (p === '/repair/bookings') {
      if (method === 'POST') {
        const s = REPAIR.find(x => x.id === body.service_id) || REPAIR[6];
        const b = { id: 'rb' + (++db.n), number: 'R-D' + db.n, status: 'new', test: true, created_at: NOW(), model: body.model, date: body.date, time: body.time, service_name: s.name, price_from: s.price_from };
        db.bookings.unshift(b); saveDb(); return b;
      }
      return db.bookings;
    }
    if (p === '/services/requests' || p === '/realty/requests' || p === '/hotels/bookings') {
      const n = ++db.n; saveDb();
      return { ok: true, number: (p === '/hotels/bookings' ? 'H-D' : p === '/realty/requests' ? 'N-D' : 'S-D') + n, test: true };
    }
    if (p === '/orders/quote') return quote(body || {});
    if (p === '/orders' && method === 'POST') {
      const q = quote(body || {});
      if (!q.lines.length) throw new DemoError(400, 'empty', 'Корзина пуста');
      const n = ++db.n;
      const o = { id: 'do' + n, number: 'D-' + n, status: 'new', test: true, created_at: NOW(), lines: q.lines, services: q.services, totals: q.totals,
        delivery: Object.assign({}, body.delivery || { type: 'pickup' }), payment_method: 'online', payment_status: 'pending',
        code: 'D-' + n + '-' + Math.random().toString(36).slice(2, 6).toUpperCase() };
      db.orders.unshift(o); saveDb();
      return orderNow(o);
    }
    if (p === '/orders') return db.orders.map(orderNow);
    if (seg[0] === 'orders' && seg[1]) {
      const o = db.orders.find(x => x.id === seg[1] || x.number === seg[1]);
      if (!o) throw new DemoError(404, 'not_found', 'Заказ не найден');
      if (seg[2] === 'pay') { o.payment_status = 'paid'; saveDb(); return { status: 'paid' }; }
      return orderNow(o);
    }
    if (p === '/realty') {
      let list = REALTY.slice(); const deal = qs.get('deal'); if (deal) list = list.filter(r => r.deal === deal);
      return { items: list, total: list.length };
    }
    if (seg[0] === 'realty' && seg[1]) { const r = REALTY.find(x => x.id === seg[1]); if (!r) throw new DemoError(404, 'not_found', 'Объявление снято'); return r; }
    if (p === '/hotels') return { items: HOTELS, total: HOTELS.length };
    if (seg[0] === 'hotels' && seg[1]) { const h = HOTELS.find(x => x.id === seg[1]); if (!h) throw new DemoError(404, 'not_found', 'Гостиница не найдена'); return h; }
    if (p === '/auth/login') {
      const phone = (body && body.phone) || '+70000000000';
      return { token: 'demo-token', user: { id: 'demo', phone, name: 'Демо-покупатель' } };
    }
    if (p === '/auth/logout') return { ok: true };
    if (p === '/me') { if (method === 'DELETE') { db.orders = []; db.bookings = []; saveDb(); return { ok: true }; } return { id: 'demo', phone: '+70000000000', name: 'Демо-покупатель' }; }
    if (p === '/favorites') {
      if (method === 'POST') { if (body.ids) db.fav = Array.from(new Set(db.fav.concat(body.ids))); else if (body.product_id && !db.fav.includes(body.product_id)) db.fav.push(body.product_id); saveDb(); return { ok: true }; }
      if (method === 'DELETE') { db.fav = db.fav.filter(x => x !== qs.get('product_id')); saveDb(); return { ok: true }; }
      return { ids: db.fav };
    }
    if (p === '/cart') { if (method === 'PUT') { db.cart = (body && body.lines) || []; saveDb(); return { ok: true }; } return { lines: db.cart }; }
    if (p === '/crash' || p === '/devices') return { ok: true };
    throw new DemoError(404, 'not_found', 'В демо-режиме этого пока нет');
  }

  window.ARGEDA_DEMO = {
    // Как fetch к серверу: небольшая задержка, чтобы были видны загрузки, и копия данных, чтобы экраны их не портили
    api(path, opts) {
      opts = opts || {};
      const method = opts.method || (opts.body ? 'POST' : 'GET');
      return new Promise((resolve, reject) => {
        setTimeout(() => {
          try { resolve(JSON.parse(JSON.stringify(route(method, path, opts.body)))); } catch (e) { reject(e); }
        }, 120 + Math.random() * 180);
      });
    },
    reset() { try { localStorage.removeItem(DB_KEY); } catch (e) { /* нечего стирать */ } },
  };
})();
