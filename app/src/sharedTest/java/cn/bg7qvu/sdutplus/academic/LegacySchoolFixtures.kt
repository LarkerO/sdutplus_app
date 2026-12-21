package cn.bg7qvu.sdutplus.academic

internal object LegacySchoolFixtures {
    const val AHUT_BASE_PATH = "/http/77726476706e69737468656265737421fae05988693160456a468ca88d1b203b/jsxsd"
    const val AHUT_BASE_URL = "https://vpncas.ahut.edu.cn" + AHUT_BASE_PATH
    const val AHUT_CAS_PREFIX = "https://vpncas.ahut.edu.cn/https/77726476706e69737468656265737421f3f652d237316943300981b98c1b263148c22164/cas"
    const val AHUT_PORTAL_URL = "https://smart.ahut.edu.cn/?path=https%3A%2F%2Fsmart.ahut.edu.cn%2F"
    const val AHUT_LOGIN_URL = AHUT_CAS_PREFIX + "/login?service=" + AHUT_PORTAL_URL
    const val LNTU_BASE_PATH = "/http-8080/77726476706e69737468656265737421fae05988693c66446b468ca88d1b203b/eams"
    const val LNTU_LOGIN_URL = "https://webvpn.lntu.edu.cn/https/77726476706e69737468656265737421f1e2559434357a467b1ac7a09641367b918300a4219f/authserver/login?service=https%3A%2F%2Fwebvpn.lntu.edu.cn%2Flogin%3Fcas_login%3Dtrue"
    const val HNAE_LOGIN_URL = "https://cas.hnae.edu.cn:8003/cas/login?service=https%3A%2F%2Fjw.hnae.edu.cn%2Fcaslogin"
}
