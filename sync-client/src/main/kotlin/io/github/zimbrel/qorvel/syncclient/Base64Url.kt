package io.github.zimbrel.qorvel.syncclient

import kotlin.io.encoding.Base64

/** As the storage writes its bytes in JSON and in headers: without padding, which is read when there is some. That of Java is not on Android 7. */
internal val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
