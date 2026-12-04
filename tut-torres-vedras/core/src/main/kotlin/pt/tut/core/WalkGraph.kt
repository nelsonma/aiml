package pt.tut.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

/** Percurso a pé pelas ruas. */
data class WalkRoute(val meters: Double, val points: List<Pair<Double, Double>>) {
    val minutes get() = Geo.walkMinutesOnStreets(meters)
}

/**
 * Rede pedonal (ruas, passeios, caminhos do OpenStreetMap) para calcular distâncias e percursos a pé
 * pelas ruas, em vez de em linha reta. Gerada por tools/osm_walk_graph.py (ficheiro walk_graph.bin).
 */
class WalkGraph private constructor(
    private val lat: DoubleArray,
    private val lon: DoubleArray,
    /** Arestas: extremos e custo (metros já com penalização de vias sem passeio). */
    private val ea: IntArray, private val eb: IntArray, private val ec: DoubleArray,
) {
    val nodeCount get() = lat.size
    private val n = lat.size
    // lista de adjacência compacta (CSR): para cada nó, índices de arestas
    private val start = IntArray(n + 1)
    private val adjEdge: IntArray
    // grelha de arestas para encontrar a rua mais próxima de um ponto
    private val minLat = lat.min(); private val minLon = lon.min()
    private val cosLat = cos(Math.toRadians((lat.min() + lat.max()) / 2))
    private val cells = HashMap<Long, IntArray>()

    init {
        for (i in ea.indices) { start[ea[i] + 1]++; start[eb[i] + 1]++ }
        for (i in 0 until n) start[i + 1] += start[i]
        adjEdge = IntArray(start[n]); val fill = start.copyOf()
        for (i in ea.indices) { adjEdge[fill[ea[i]]++] = i; adjEdge[fill[eb[i]]++] = i }
        val tmp = HashMap<Long, MutableList<Int>>()
        for (e in ea.indices) {
            val (y0, x0) = cell(lat[ea[e]], lon[ea[e]]); val (y1, x1) = cell(lat[eb[e]], lon[eb[e]])
            for (y in minOf(y0, y1)..maxOf(y0, y1)) for (x in minOf(x0, x1)..maxOf(x0, x1))
                tmp.getOrPut(key(y, x)) { mutableListOf() }.add(e)
        }
        for ((k, v) in tmp) cells[k] = v.toIntArray()
    }

    private fun cell(la: Double, lo: Double) =
        floor((la - minLat) * 111_320 / CELL_M).toInt() to floor((lo - minLon) * 111_320 * cosLat / CELL_M).toInt()
    private fun key(y: Int, x: Int) = (y.toLong() shl 32) or (x.toLong() and 0xffffffffL)

    /** Ponto colocado sobre a rua mais próxima: aresta [e], fração [t] de a para b, [offM] metros até à rua. */
    private class Snap(val e: Int, val t: Double, val offM: Double, val lat: Double, val lon: Double)

    private fun snap(la: Double, lo: Double): Snap? {
        val (cy, cx) = cell(la, lo)
        var best: Snap? = null
        for (r in 0..SNAP_RINGS) {
            for (y in cy - r..cy + r) for (x in cx - r..cx + r) {
                if (r > 0 && y != cy - r && y != cy + r && x != cx - r && x != cx + r) continue
                for (e in cells[key(y, x)] ?: continue) {
                    val s = project(e, la, lo)
                    if (best == null || s.offM < best.offM) best = s
                }
            }
            // já encontrou algo mais perto do que o anel seguinte pode ter
            if (best != null && best.offM <= r * CELL_M) break
        }
        return best?.takeIf { it.offM <= MAX_SNAP_M }
    }

    private fun project(e: Int, la: Double, lo: Double): Snap {
        val a = ea[e]; val b = eb[e]
        val k = 111_320.0
        val ax = lon[a] * k * cosLat; val ay = lat[a] * k
        val bx = lon[b] * k * cosLat; val by = lat[b] * k
        val px = lo * k * cosLat; val py = la * k
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        val qx = ax + t * dx; val qy = ay + t * dy
        return Snap(e, t, hypot(px - qx, py - qy), qy / k, qx / (k * cosLat))
    }

    private class Search(val dist: DoubleArray, val prev: IntArray, val origin: Snap)

    /** Dijkstra a partir de um ponto, até [maxM] metros. */
    private fun search(la: Double, lo: Double, maxM: Double): Search? {
        val o = snap(la, lo) ?: return null
        val dist = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val prev = IntArray(n) { -1 }
        val pq = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        val c = ec[o.e]
        dist[ea[o.e]] = o.t * c; dist[eb[o.e]] = (1 - o.t) * c
        prev[ea[o.e]] = ORIGIN; prev[eb[o.e]] = ORIGIN
        pq.add(dist[ea[o.e]] to ea[o.e]); pq.add(dist[eb[o.e]] to eb[o.e])
        while (pq.isNotEmpty()) {
            val (d, u) = pq.poll()
            if (d > dist[u] || d > maxM) continue
            for (i in start[u] until start[u + 1]) {
                val e = adjEdge[i]; val v = if (ea[e] == u) eb[e] else ea[e]
                val nd = d + ec[e]
                if (nd < dist[v]) { dist[v] = nd; prev[v] = u; pq.add(nd to v) }
            }
        }
        return Search(dist, prev, o)
    }

    /** Distância pelas ruas (com a ligação do ponto à rua) a partir de uma pesquisa já feita. */
    private fun distanceTo(s: Search, la: Double, lo: Double): Pair<Double, Snap>? {
        val t = snap(la, lo) ?: return null
        val o = s.origin
        val c = ec[t.e]
        var best = minOf(s.dist[ea[t.e]] + t.t * c, s.dist[eb[t.e]] + (1 - t.t) * c)
        if (t.e == o.e) best = minOf(best, kotlin.math.abs(t.t - o.t) * c)
        if (best.isInfinite()) return null
        return (best + o.offM + t.offM) to t
    }

    /** Distâncias a pé pelas ruas de um ponto para vários pontos (nulo onde não há caminho até [maxM]). */
    fun distances(fromLat: Double, fromLon: Double, targets: List<Pair<Double, Double>>, maxM: Double = 3000.0): List<Double?>? {
        val s = search(fromLat, fromLon, maxM) ?: return null
        return targets.map { (la, lo) -> distanceTo(s, la, lo)?.first?.takeIf { it <= maxM * 1.2 } }
    }

    private val cache = object : LinkedHashMap<String, WalkRoute?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WalkRoute?>?) = size > 64
    }

    /** Percurso a pé pelas ruas, para desenhar no mapa. Nulo se algum dos pontos estiver longe das ruas conhecidas. */
    fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, maxM: Double = 6000.0): WalkRoute? {
        val k = "%.5f,%.5f,%.5f,%.5f".format(fromLat, fromLon, toLat, toLon)
        synchronized(cache) { if (cache.containsKey(k)) return cache[k] }
        val r = computeRoute(fromLat, fromLon, toLat, toLon, maxM)
        synchronized(cache) { cache[k] = r }
        return r
    }

    private fun computeRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, maxM: Double): WalkRoute? {
        val s = search(fromLat, fromLon, maxM) ?: return null
        val (meters, t) = distanceTo(s, toLat, toLon) ?: return null
        val o = s.origin
        val pts = ArrayList<Pair<Double, Double>>()
        pts += toLat to toLon
        pts += t.lat to t.lon
        val c = ec[t.e]
        val viaA = s.dist[ea[t.e]] + t.t * c
        val viaB = s.dist[eb[t.e]] + (1 - t.t) * c
        val direct = if (t.e == o.e) kotlin.math.abs(t.t - o.t) * c else Double.POSITIVE_INFINITY
        if (direct > minOf(viaA, viaB)) {
            var u = if (viaA <= viaB) ea[t.e] else eb[t.e]
            while (u >= 0) { pts += lat[u] to lon[u]; u = s.prev[u] }
        }
        pts += o.lat to o.lon
        pts += fromLat to fromLon
        pts.reverse()
        return WalkRoute(meters, pts)
    }

    companion object {
        private const val CELL_M = 150.0
        private const val SNAP_RINGS = 3
        /** Um ponto a mais do que isto de qualquer rua conhecida fica fora da rede. */
        private const val MAX_SNAP_M = 400.0
        private const val ORIGIN = -2

        fun fromBytes(bytes: ByteArray): WalkGraph {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4).also { b.get(it) }
            require(String(magic) == "TUTW") { "walk_graph inválido" }
            require(b.int == 1) { "versão de walk_graph não suportada" }
            val n = b.int
            val la = DoubleArray(n); val lo = DoubleArray(n)
            for (i in 0 until n) { la[i] = b.int / 1e6; lo[i] = b.int / 1e6 }
            val m = b.int
            val ea = IntArray(m); val eb = IntArray(m); val ec = DoubleArray(m)
            for (i in 0 until m) { ea[i] = b.int; eb[i] = b.int; ec[i] = (b.short.toInt() and 0xffff) / 10.0 }
            return WalkGraph(la, lo, ea, eb, ec)
        }
    }
}
