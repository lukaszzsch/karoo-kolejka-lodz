package pl.kolejka.karoo.extension

import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.HttpResponseState
import io.hammerhead.karooext.models.OnHttpResponse
import io.hammerhead.karooext.models.OnLocationChanged
import io.hammerhead.karooext.models.OnNavigationState
import io.hammerhead.karooext.models.OnNavigationState.NavigationState
import io.hammerhead.karooext.models.LaunchPinDrop
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.Symbol
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import pl.kolejka.karoo.domain.geo.LatLon
import pl.kolejka.karoo.domain.model.Station
import pl.kolejka.karoo.domain.route.NavInput
import pl.kolejka.karoo.domain.route.NavResubscribeWatchdog
import pl.kolejka.karoo.log.FileLog

/** Surowe wartości strumieni; null = brak (stan inny niż Streaming albo brak pola). */
data class RawStreams(
    val distanceToDestination: Double? = null,
    val timeOfArrival: Double? = null,
    val timeToDestination: Double? = null,
    val averageSpeed: Double? = null,
)

/** Wynik żądania HTTP przez Karoo; [status] 0 = brak połączenia (szczegóły w [error]). */
class HttpResult(val status: Int, val body: ByteArray?, val error: String?)

/**
 * Jedyny punkt dostępu do Karoo (SPEC 2, reguła z CLAUDE.md). Implementacja symulowana
 * przyjdzie w fazie 4.
 */
interface KarooSource {
    /** Stan nawigacji z obejściem P1 (ponowna subskrypcja). */
    val navigation: Flow<NavInput>
    fun stream(dataTypeId: String): Flow<StreamState>

    /** Czy trwa nagrywanie jazdy (pauza też się liczy jako jazda). */
    val recording: Flow<Boolean>

    /**
     * Bieżąca pozycja (karoo-ext 1.1.3+: `OnLocationChanged`). Subskrybowana tylko przez
     * kafelek w trybie awaryjnym, gdy jest widoczny (SPEC 6.10, 11.2).
     */
    val location: Flow<LatLon>

    /** „Prowadź do stacji" — Karoo otwiera pinezkę z opcją nawigacji (SPEC 4.1). */
    fun navigateTo(station: Station): Boolean

    /**
     * GET przez „najlepsze połączenie Karoo" (`MakeHttpRequest`, działa też przez mostek
     * z telefonem; odpowiedź ≤ 100 KB, docs/device-findings.md). Null, gdy Karoo niepołączone,
     * żądanie odrzucone albo minął [timeoutMs].
     */
    suspend fun httpGet(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult?
}

class RealKarooSource(private val karoo: KarooSystemService) : KarooSource {

    @OptIn(ExperimentalCoroutinesApi::class)
    override val navigation: Flow<NavInput> = channelFlow {
        val events = MutableSharedFlow<Any>(extraBufferCapacity = 8)
        val resubscribe = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val navField = stream(DataType.Type.DISTANCE_TO_DESTINATION).map {
            (it as? StreamState.Streaming)?.dataPoint?.values?.get(DataType.Field.NAVIGATION_STATE)
        }
        launch {
            NavResubscribeWatchdog().triggers(navField, events).collect {
                FileLog.w("P1: brak OnNavigationState po zmianie NAVIGATION_STATE — ponowna subskrypcja")
                resubscribe.tryEmit(Unit)
            }
        }
        resubscribe.onStart { emit(Unit) }.collectLatest {
            karoo.consumerFlow<OnNavigationState>().collect {
                events.tryEmit(Unit)
                send(it.state.toNavInput())
            }
        }
    }

    override fun stream(dataTypeId: String): Flow<StreamState> = karoo.streamDataFlow(dataTypeId)

    override val recording: Flow<Boolean> = karoo.consumerFlow<RideState>().map { it !is RideState.Idle }

    override val location: Flow<LatLon> = karoo.consumerFlow<OnLocationChanged>().map { LatLon(it.lat, it.lng) }

    override fun navigateTo(station: Station): Boolean = karoo.dispatch(
        LaunchPinDrop(
            Symbol.POI(
                id = "stacja-${station.id}",
                lat = station.pos.lat,
                lng = station.pos.lon,
                type = Symbol.POI.Types.TRANSIT_CENTER,
                name = station.name,
            ),
        ),
    ).also { FileLog.i("Prowadź do stacji ${station.name}: dispatched=$it") }

    override suspend fun httpGet(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? {
        if (!karoo.connected) return null
        val done = withTimeoutOrNull(timeoutMs) {
            callbackFlow {
                val id = karoo.addConsumer(
                    OnHttpResponse.MakeHttpRequest("GET", url, headers = headers, waitForConnection = false),
                    onError = { close() },
                ) { event: OnHttpResponse ->
                    (event.state as? HttpResponseState.Complete)?.let { trySend(it) }
                }
                awaitClose { karoo.removeConsumer(id) }
            }.firstOrNull()
        } ?: return null
        return HttpResult(done.statusCode, done.body, done.error)
    }

    private fun NavigationState.toNavInput(): NavInput = when (this) {
        NavigationState.Idle -> NavInput.Idle
        is NavigationState.NavigatingRoute -> NavInput.Route(routePolyline, routeDistance, reversed, name, rejoinPolyline)
        is NavigationState.NavigatingToDestination -> NavInput.Destination(LatLon(destination.lat, destination.lng), polyline)
    }
}

/** Pierwsze pole strumienia (dla typów z jednym polem) albo wskazane pole. */
fun StreamState.value(field: String? = null): Double? {
    val values = (this as? StreamState.Streaming)?.dataPoint?.values ?: return null
    return if (field != null) values[field] else values.values.firstOrNull()
}
