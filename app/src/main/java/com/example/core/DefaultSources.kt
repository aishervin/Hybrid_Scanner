package com.example.core

import com.example.model.ProtocolOption
import com.example.model.TransportOption

object DefaultSources {
    const val DEFAULT_REMARK = "Join ☬SHΞN™ 🚸 [Telegramer.page.dev] "
    const val DEFAULT_MAX_OUTPUT = 2000

    val DEFAULT_PROTOCOLS = listOf(
        ProtocolOption("vless", "VLESS", true),
        ProtocolOption("vmess", "VMESS", false),
        ProtocolOption("hysteria2", "HYSTERIA2", false),
        ProtocolOption("trojan", "TROJAN", false),
        ProtocolOption("ss", "SS", false),
        ProtocolOption("hysteria", "HYSTERIA", false)
    )

    val DEFAULT_TRANSPORTS = listOf(
        TransportOption("ws", "WS", true),
        TransportOption("grpc", "GRPC", true),
        TransportOption("tcp", "TCP", true),
        TransportOption("tls", "TLS", true),
        TransportOption("httpupgrade", "HTTPUPGRADE", false),
        TransportOption("splithttp", "SPLITHTTP", false),
        TransportOption("xhttp", "XHTTP", false),
        TransportOption("h2", "H2", false),
        TransportOption("quic", "QUIC", false)
    )

    val URLS: List<String> = listOf(
        "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/refs/heads/main/all/configs.txt",
        "https://raw.githubusercontent.com/shervinofpersia/Config/refs/heads/main/ProxyNg.json",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/Vless-Reality-White-Lists-Rus-Mobile.txt",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/BLACK_VLESS_RUS_mobile.txt",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/WHITE-CIDR-RU-checked.txt",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/BLACK_VLESS_RUS.txt",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/refs/heads/main/BLACK_SS+All_RUS.txt",
        "https://raw.githubusercontent.com/Mosifree/-FREE2CONFIG/refs/heads/main/FRAGMENT",
        "https://raw.githubusercontent.com/ShadowException/VPN/refs/heads/main/configs/VPN-cat",
        "https://raw.githubusercontent.com/F0rc3Run/F0rc3Run/refs/heads/main/splitted-by-protocol/vless.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-config/refs/heads/main/Sub1.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/refs/heads/main/Sub2.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/refs/heads/main/Sub3.txt",
        "https://raw.githubusercontent.com/ALIILAPRO/v2rayNG-Config/refs/heads/main/sub.txt",
        "https://raw.githubusercontent.com/Pawdroid/Free-servers/refs/heads/main/sub",
        "https://raw.githubusercontent.com/ermaozi/get_subscribe/refs/heads/main/subscribe/v2ray.txt",
        "https://empty-mouse-fbb7.alizareh4024.workers.dev/sync?sub=%D8%B3%D9%88%D8%B3%D9%85%D8%A7%D8%B1%F0%9F%A6%8E",
        "https://raw.githubusercontent.com/pytimusprime/FreeV2ray/refs/heads/main/all_servers.txt",
        "https://raw.githubusercontent.com/ThomasJasperthecat/sub/refs/heads/main/sublist1.txt",
        "https://raw.githubusercontent.com/masir-sefid/Sub/refs/heads/main/@Masir_Sefid.txt",
        "https://raw.githubusercontent.com/masir-sefid/Sub/refs/heads/main/Telegram-Channel-@Masir_Sefid.txt",
        "https://raw.githubusercontent.com/AmyraxVPN-Main/AmyraxVPN/refs/heads/main/AmyraxVPN.txt",
        "https://raw.githubusercontent.com/barry-far/V2ray-config/refs/heads/main/All_Configs_base64_Sub.txt",
        "https://v2.alicivil.workers.dev",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/all_sub.txt",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt",
        "https://raw.githubusercontent.com/Danialsamadi/v2go/refs/heads/main/AllConfigsSub.txt",
        "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/main/top100.txt",
        "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/refs/heads/main/protocols/vless_base64.txt",
        "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/refs/heads/main/protocols/vmess_base64.txt",
        "https://raw.githubusercontent.com/0xRadikal/Free-v2ray-Configs/refs/heads/main/protocols/hysteria2_base64.txt",
        "https://raw.githubusercontent.com/Alirewa/V2ray-Configs/main/config.txt",
        "https://raw.githubusercontent.com/3000S-HTTP/sNSub/main/output/best59_base64.txt",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/subs/sub1.txt",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/subs/sub2.txt",
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/hysteria2.txt",
        "https://raw.githubusercontent.com/itsyebekhe/PSG/main/lite/subscriptions/xray/reality",
        "https://raw.githubusercontent.com/itsyebekhe/PSG/main/lite/subscriptions/xray/vless",
        "https://raw.githubusercontent.com/MahanKenway/Freedom-V2Ray/main/configs/mix.txt",
        "https://raw.githubusercontent.com/MahanKenway/Pusheen-V2Ray/main/configs/mix.txt",
        "https://raw.githubusercontent.com/MohammadBahemmat/V2ray-Collector/main/all_servers.txt",
        "https://raw.githubusercontent.com/ShatakVPN/ConfigForge-V2Ray/main/configs/all.txt",
        "https://raw.githubusercontent.com/V2HUBIR/V2HUBIR-Free-V2Ray-Configs-free-Sub/main/sub_base64.txt",
        "https://raw.githubusercontent.com/DukeMehdi/FreeList-V2ray-Configs/refs/heads/main/Configs/All-DukeMehdi-Configs.txt",
        "https://raw.githubusercontent.com/coldwater-10/V2ray-Config/main/Sub2.txt",
        "https://raw.githubusercontent.com/mohamadfg-dev/telegram-v2ray-configs-collector/main/category/tcp.txt",
        "https://raw.githubusercontent.com/Farid-Karimi/Config-Collector/refs/heads/main/mixed_iran.txt",
        "https://raw.githubusercontent.com/morpheusadam/v2ray-config/main/subs/all.txt",
        "https://raw.githubusercontent.com/mfuu/FreeProxies/master/sub",
        "https://raw.githubusercontent.com/Mosifree/-FREE2CONFIG/refs/heads/main/Reality",
        "https://raw.githubusercontent.com/Argh94/V2RayAutoConfig/refs/heads/main/configs/Hysteria2.txt",
        "https://github.com/Argh94/Proxy-List/raw/refs/heads/main/All_Config.txt",
        "https://github.com/sakha1370/OpenRay/raw/refs/heads/main/output/all_valid_proxies.txt",
        "https://raw.githubusercontent.com/iboxz/free-v2ray-collector/main/main/mix.txt",
        "https://raw.githubusercontent.com/EEvanescence/4Diana/main/AllConfigsSub.txt",
        "https://raw.githubusercontent.com/hamedp-71/Sub_Checker_Creator/refs/heads/main/final.txt",
        "https://raw.githubusercontent.com/teknovpnhub/v2ray-subscription/refs/heads/main/servers.txt"
    )
}
