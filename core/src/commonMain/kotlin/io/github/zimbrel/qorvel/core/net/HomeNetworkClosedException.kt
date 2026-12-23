package io.github.zimbrel.qorvel.core.net

import kotlinx.io.IOException

/** The system keeps the app away from the network the device is on, where what was asked for is. Quotes no address. */
class HomeNetworkClosedException : IOException("home network closed to the app")
