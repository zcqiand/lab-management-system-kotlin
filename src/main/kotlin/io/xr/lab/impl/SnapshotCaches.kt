package io.xr.lab.impl

import io.xr.lab.shared.models.MenuNode
import java.time.Instant

private const val CACHE_TTL_SECONDS = 30L * 60
private const val DEFAULT_GROUP_ICON = "resource"
private const val DEFAULT_PAGE_ICON = "file"
private const val MENU_TYPE_GROUP = "group"

/**
 * lab 家族在 saas 注册的 appCode（seeds apps.json 镜像）+ per-locale 孪生（B 案镜像波双键，五语补全 2026-12-31 六键，
 * 正典=lab-nextjs menu-snapshot.ts）。
 */
const val LAB_APP_CODE = "lab-management"
const val LAB_APP_CODE_EN = "lab-management-en"
const val LAB_APP_CODE_TW = "lab-management-tw"

/**
 * B 案五语补全（2026-12-31，alice-ja 空菜单实付）：saas per-locale 孪生键全集。 新语言进家族须三处同批：saas client
 * 注册、本清单、appCodeForLocale。
 */
val PER_LOCALE_APP_CODES =
    listOf(
        LAB_APP_CODE_TW,
        LAB_APP_CODE_EN,
        "lab-management-ja",
        "lab-management-de",
        "lab-management-es",
    )

/** appCodeForLocale 映射键（en/ja/de/es；zh-tw 族在其前单独分流）。 */
private val PER_LOCALE_KEYS = listOf("en", "ja", "de", "es")

/**
 * locale → 快照键（五语补全 2026-12-31，alice-ja 空菜单实付，正典=lab-nextjs menu-snapshot.ts 逐字镜像）：入参吃**全标签**
 * （"zh-TW"/"ja-JP"，调用方勿再截首主子标签）。zh-tw/zh-tw- 前缀 → tw 孪生键；en/ja/de/es 精确或 `-` 前缀 → 对应孪生键；
 * zh/zh-CN/zh-HK 等其余 zh 族（含 null/空串/乱值）→ base 键。新语言进家族须三处同批：saas client
 * 注册、[PER_LOCALE_APP_CODES]、本映射。
 */
/**
 * locale → 快照键（五语补全 2026-12-31，alice-ja 空菜单实付，正典=lab-nextjs menu-snapshot.ts 逐字镜像）：入参吃**全标签**
 * （"zh-TW"/"ja-JP"，调用方勿再截首主子标签）。zh-tw/zh-tw- 前缀 → tw 孪生键；en/ja/de/es 精确或 `-` 前缀 → 对应孪生键；
 * zh/zh-CN/zh-HK 等其余 zh 族（含 null/空串/乱值）→ base 键。新语言进家族须三处同批：saas client
 * 注册、[PER_LOCALE_APP_CODES]、本映射。
 */
fun appCodeForLocale(locale: String?): String {
  val norm = locale?.trim()?.lowercase() ?: ""
  // zh 族拆分在前：zh-TW → -tw；zh/zh-CN/zh-HK 等其余 → base
  val twinKey =
      when {
        norm.isEmpty() -> null
        norm == "zh-tw" || norm.startsWith("zh-tw-") -> LAB_APP_CODE_TW
        else ->
            PER_LOCALE_KEYS.firstOrNull { norm == it || norm.startsWith("$it-") }
                ?.let { "lab-management-$it" }
      }
  return twinKey ?: LAB_APP_CODE
}

/**
 * Accept-Language 首段解析 → 快照键（五语补全 2026-12-31，正典=lab-nextjs menus route）：逗号切首段 → 分号截 → trim，
 * **全标签**透传 [appCodeForLocale]——不再截首主子标签（zh-TW 被截成 zh 则 tw 键永远选不中的实付指纹）。
 */
fun menusAppCodeFrom(header: String?): String {
  if (header == null) return appCodeForLocale(null)
  val head = header.substringBefore(',').substringBefore(';').trim()
  return appCodeForLocale(head)
}

/**
 * saas 菜单节点 → 排序稳定的出边列表：sortOrder null 殿后，余者升序 （fastapi menu_cache.sort key 镜像：sortOrder
 * nullsLast）。
 */
private fun sortedBySortOrder(nodes: List<SaasMenuNode>): List<SaasMenuNode> =
    nodes.sortedWith(compareBy<SaasMenuNode> { it.sortOrder == null }.thenBy { it.sortOrder ?: 0 })

/**
 * saas 菜单树 → lab 契约 MenuNode 递归映射（SaasMenuMapper 镜像）： label=title??code??id（saas 名称字段是
 * title，2026-09-14 实测）；icon 缺省按 type 兜。
 */
fun mapSaasMenus(roots: List<SaasMenuNode>): List<MenuNode> = roots.map(::mapNode)

private fun mapNode(src: SaasMenuNode): MenuNode {
  val icon =
      src.icon?.takeIf { it.isNotEmpty() }
          ?: if (src.type == MENU_TYPE_GROUP) DEFAULT_GROUP_ICON else DEFAULT_PAGE_ICON
  val children = sortedBySortOrder(src.children).map(::mapNode)
  return MenuNode(
      id = src.id,
      label =
          src.title?.takeIf { it.isNotEmpty() } ?: src.code?.takeIf { it.isNotEmpty() } ?: src.id,
      path = src.path,
      icon = icon,
      children = children.ifEmpty { null },
  )
}

/**
 * per-user 快照缓存（TTL 30min，miss 清除）。菜单/成员资格两个实例化用法； miss → Phase 5 menus 503 / me 401——本切片只写不读。
 * ConcurrentHashMap：ktor Netty 多 worker 并发读写同一用户（双标签页 refresh+SSO 交错），HashMap 有丢写窗口（终审 I1）。
 */
class SnapshotCache<T> private constructor(private val ttlSeconds: Long) {

  private val snapshots = java.util.concurrent.ConcurrentHashMap<String, Pair<T, Instant>>()

  fun put(userId: String, value: T) {
    snapshots[userId] = value to Instant.now().plusSeconds(ttlSeconds)
  }

  fun get(userId: String?): T? {
    val (value, expiresAt) = userId?.let { snapshots[it] } ?: return null
    return if (expiresAt.isBefore(Instant.now())) {
      snapshots.remove(userId)
      null
    } else {
      value
    }
  }

  companion object {

    fun <T> create(): SnapshotCache<T> = SnapshotCache(CACHE_TTL_SECONDS)
  }
}
