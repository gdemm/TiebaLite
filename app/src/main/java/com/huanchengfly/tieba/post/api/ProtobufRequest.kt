package com.huanchengfly.tieba.post.api

import android.content.Context
import android.os.Build
import com.huanchengfly.tieba.post.App
import com.huanchengfly.tieba.post.api.models.OAID
import com.huanchengfly.tieba.post.api.models.protos.AppPosInfo
import com.huanchengfly.tieba.post.api.models.protos.CommonRequest
import com.huanchengfly.tieba.post.api.models.protos.frsPage.AdParam
import com.huanchengfly.tieba.post.api.retrofit.RetrofitTiebaApi
import com.huanchengfly.tieba.post.api.retrofit.body.MyMultipartBody
import com.huanchengfly.tieba.post.toJson
import com.huanchengfly.tieba.post.utils.AccountUtil
import com.huanchengfly.tieba.post.utils.CacheUtil.base64Encode
import com.huanchengfly.tieba.post.utils.ClientUtils
import com.huanchengfly.tieba.post.utils.CuidUtils
import com.huanchengfly.tieba.post.utils.DeviceUtils
import com.huanchengfly.tieba.post.utils.MobileInfoUtil
import com.huanchengfly.tieba.post.utils.UIDUtil
import com.squareup.wire.Message
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val BOUNDARY = "--------7da3d81520810*"

fun buildProtobufRequestBody(
    data: Message<*, *>,
    clientVersion: ClientVersion = ClientVersion.TIEBA_V11,
    needSToken: Boolean = true,
): MyMultipartBody {
    return MyMultipartBody.Builder(BOUNDARY)
        .apply {
            setType(MyMultipartBody.FORM)
            if (clientVersion == ClientVersion.TIEBA_V11) {
                addFormDataPart(Param.CLIENT_VERSION, clientVersion.version)
            }
            if (needSToken) {
                val sToken = AccountUtil.getSToken()
                if (sToken != null) addFormDataPart(Param.STOKEN, sToken)
            }
            addFormDataPart("data", "file", data.encode().toRequestBody())
        }
        .build()
}

fun buildAdParam(
    load_count: Int = 0,
    refresh_count: Int = 4,
    yoga_lib_version: String? = "1.0"
): AdParam {
    return AdParam(
        load_count = load_count,
        refresh_count = refresh_count,
        yoga_lib_version = yoga_lib_version
    )
}

fun buildAppPosInfo(): AppPosInfo {
    return AppPosInfo(
        addr_timestamp = 0L,
        ap_connected = true,
        ap_mac = "02:00:00:00:00:00",
        asp_shown_info = "",
        coordinate_type = "BD09LL"
    )
}

fun buildCommonRequest(
    context: Context = App.INSTANCE,
    clientVersion: ClientVersion = ClientVersion.TIEBA_V11,
    bduss: String? = null,
    stoken: String? = null,
    tbs: String? = null,
    guestIdentity: Boolean = false,
    guestCuidParam: String? = null,
): CommonRequest {
    // 游客用全新随机设备标识，且 header/body/cookie 必须同一 cuid
    // （beta.7 各处各随机一个，身份不一致像伪造请求）；机型/系统/屏幕用通用值，
    // 不泄漏本机指纹，避免服务端按设备关联回本机继续过滤回复
    val guestCuid = if (guestIdentity) guestCuidParam
        ?: java.util.UUID.randomUUID().toString().replace("-", "") else null
    val guestModel = "SM-S9180"
    val guestBrand = "samsung"
    return when (clientVersion) {
    ClientVersion.TIEBA_V11 -> {
        CommonRequest(
            BDUSS = if (guestIdentity) "" else bduss ?: AccountUtil.getBduss(),
            _client_id = if (guestIdentity) "wappc_${System.currentTimeMillis()}_123" else ClientUtils.clientId ?: RetrofitTiebaApi.randomClientId,
            _client_type = 2,
            _client_version = clientVersion.version,
            _os_version = if (guestIdentity) "15" else "${Build.VERSION.SDK_INT}",
            _phone_imei = if (guestIdentity) "" else MobileInfoUtil.getIMEI(context),
            _timestamp = System.currentTimeMillis(),
            brand = if (guestIdentity) guestBrand else Build.BRAND,
            c3_aid = if (guestIdentity) "" else UIDUtil.getAid(),
            cuid = guestCuid ?: CuidUtils.getNewCuid(),
            cuid_galaxy2 = guestCuid ?: CuidUtils.getNewCuid(),
            cuid_gid = "",
            from = "1024324o",
            is_teenager = 0,
            lego_lib_version = "3.0.0",
            model = if (guestIdentity) guestModel else Build.MODEL,
            net_type = 1,
            oaid = if (guestIdentity) "" else OAID().toJson(),
            pversion = "1.0.3",
            sample_id = if (guestIdentity) null else ClientUtils.sampleId,
            stoken = if (guestIdentity) "" else stoken ?: AccountUtil.getSToken(),
        )
    }

    ClientVersion.TIEBA_V12, ClientVersion.TIEBA_V22 -> {
        val isV22 = clientVersion == ClientVersion.TIEBA_V22
        CommonRequest(
            BDUSS = bduss ?: AccountUtil.getBduss(),
            _client_id = if (guestIdentity) "wappc_${System.currentTimeMillis()}_123" else ClientUtils.clientId ?: RetrofitTiebaApi.randomClientId,
            _client_type = 2,
            _client_version = clientVersion.version,
            _os_version = if (guestIdentity) "15" else "${Build.VERSION.SDK_INT}",
            _phone_imei = if (guestIdentity) "" else MobileInfoUtil.getIMEI(context),
            _timestamp = System.currentTimeMillis(),
            active_timestamp = if (guestIdentity) System.currentTimeMillis() else ClientUtils.activeTimestamp,
            android_id = if (guestIdentity) "" else base64Encode(UIDUtil.getAndroidId("000")),
            brand = if (guestIdentity) guestBrand else Build.BRAND,
            c3_aid = if (guestIdentity) "" else UIDUtil.getAid(),
            cmode = 1,
            cuid = guestCuid ?: CuidUtils.getNewCuid(),
            cuid_galaxy2 = guestCuid ?: CuidUtils.getNewCuid(),
            cuid_gid = "",
            event_day = SimpleDateFormat("yyyyMdd", Locale.getDefault()).format(
                Date(
                    System.currentTimeMillis()
                )
            ),
            extra = "",
            first_install_time = if (guestIdentity) System.currentTimeMillis() - 7L * 24 * 3600 * 1000 else App.Config.appFirstInstallTime,
            framework_ver = if (isV22) "4220001" else "3340042",
            from = "1020031h",
            is_teenager = 0,
            last_update_time = if (guestIdentity) System.currentTimeMillis() - 24L * 3600 * 1000 else App.Config.appLastUpdateTime,
            lego_lib_version = "3.0.0",
            model = if (guestIdentity) guestModel else Build.MODEL,
            net_type = 1,
            oaid = "",
            personalized_rec_switch = 1,
            pversion = "1.0.3",
            q_type = 0,
            sample_id = if (guestIdentity) null else ClientUtils.sampleId,
            scr_dip = if (guestIdentity) 2.75 else App.ScreenInfo.DENSITY.toDouble(),
            scr_h = if (guestIdentity) 2400 else getScreenHeight(),
            scr_w = if (guestIdentity) 1080 else getScreenWidth(),
            sdk_ver = if (isV22) "3.36.0" else "2.34.0",
            start_scheme = "",
            start_type = 1,
            stoken = stoken ?: AccountUtil.getSToken(),
            swan_game_ver = if (isV22) "2035000" else "1038000",
            tbs = if (isV22) null else tbs,
            user_agent = getUserAgent("tieba/${clientVersion.version}"),
            z_id = if (bduss != null) null else AccountUtil.getAccountInfo { zid }
        )
    }

    ClientVersion.TIEBA_V12_POST -> {
        CommonRequest(
            BDUSS = if (guestIdentity) "" else AccountUtil.getBduss(),
            _client_id = if (guestIdentity) "wappc_${System.currentTimeMillis()}_123" else ClientUtils.clientId ?: RetrofitTiebaApi.randomClientId,
            _client_type = 2,
            _client_version = clientVersion.version,
            _os_version = if (guestIdentity) "15" else "${Build.VERSION.SDK_INT}",
            _phone_imei = if (guestIdentity) "" else MobileInfoUtil.getIMEI(context),
            _timestamp = System.currentTimeMillis(),
            active_timestamp = if (guestIdentity) System.currentTimeMillis() else ClientUtils.activeTimestamp,
            android_id = if (guestIdentity) "" else UIDUtil.getAndroidId("000"),
            applist = "",
            brand = if (guestIdentity) guestBrand else Build.BRAND,
            c3_aid = if (guestIdentity) "" else UIDUtil.getAid(),
            cmode = 1,
            cuid = guestCuid ?: CuidUtils.getNewCuid(),
            cuid_galaxy2 = guestCuid ?: CuidUtils.getNewCuid(),
            cuid_gid = "",
            device_score = if (guestIdentity) "" else "${DeviceUtils.getDeviceScore()}",
            event_day = SimpleDateFormat("yyyyMdd", Locale.getDefault()).format(
                Date(
                    System.currentTimeMillis()
                )
            ),
            extra = "",
            first_install_time = if (guestIdentity) System.currentTimeMillis() - 7L * 24 * 3600 * 1000 else App.Config.appFirstInstallTime,
            framework_ver = "3340042",
            from = "1020031h",
            is_teenager = 0,
            last_update_time = if (guestIdentity) System.currentTimeMillis() - 24L * 3600 * 1000 else App.Config.appLastUpdateTime,
            lego_lib_version = "3.0.0",
            model = if (guestIdentity) guestModel else Build.MODEL,
            net_type = 1,
            oaid = if (guestIdentity) "" else App.Config.encodedOAID,
            personalized_rec_switch = 1,
            pversion = "1.0.3",
            q_type = 0,
            sample_id = if (guestIdentity) null else ClientUtils.sampleId,
            scr_dip = if (guestIdentity) 2.75 else App.ScreenInfo.DENSITY.toDouble(),
            scr_h = if (guestIdentity) 2400 else getScreenHeight(),
            scr_w = if (guestIdentity) 1080 else getScreenWidth(),
            sdk_ver = "2.34.0",
            start_scheme = "",
            start_type = 1,
            stoken = if (guestIdentity) "" else AccountUtil.getSToken(),
            swan_game_ver = "1038000",
            tbs = tbs,
            user_agent = getUserAgent("tieba/${clientVersion.version}"),
            z_id = if (guestIdentity) null else AccountUtil.getAccountInfo { zid }
        )
    }
    }
}
