package to.sava.cloudmarksmultiplatform.sync

import to.sava.cloudmarksmultiplatform.remote.DeleteObjectResult
import to.sava.cloudmarksmultiplatform.remote.ListObjectsResult
import to.sava.cloudmarksmultiplatform.remote.ListedObject
import to.sava.cloudmarksmultiplatform.remote.ObjectStore
import to.sava.cloudmarksmultiplatform.storage.Manifest
import to.sava.cloudmarksmultiplatform.storage.foldersKeyPrefix
import to.sava.cloudmarksmultiplatform.storage.isUuidShape
import to.sava.cloudmarksmultiplatform.storage.itemsFileKey
import to.sava.cloudmarksmultiplatform.storage.referencedItemsFileKeys
import kotlin.time.Instant

private const val FORBIDDEN_DETAIL = "HTTP 403"

/**
 * 一覧の結果のうち、読めなかったものを失敗にする。
 *
 * `403` は [SyncFailure.Forbidden]、結果が不明なものは [SyncFailure.Unreachable]、そのほかの失敗は [SyncFailure.Other]。
 *
 * @throws IllegalArgumentException [result] が [ListObjectsResult.Listed] のとき
 */
internal fun listFailureOf(result: ListObjectsResult): SyncFailure =
    when (result) {
        ListObjectsResult.Forbidden -> SyncFailure.Forbidden
        is ListObjectsResult.Unknown -> SyncFailure.Unreachable(result.detail)
        is ListObjectsResult.Failed -> SyncFailure.Other(result.detail)
        is ListObjectsResult.Listed -> throw IllegalArgumentException("読めなかった一覧の結果でない")
    }

/**
 * マニフェストから参照されなくなった項目ファイルを消す。手順は `docs/storage-format.md` の「古いファイルの削除」のとおり。
 *
 * `<プレフィックス>/folders/` の一覧を最後まで読んでから、マニフェストをローカルキャッシュを使わずに GET し、読み書きできるもののときだけ続ける。
 * `folders/<UUID>/<UUID>.jsonl.gz` の形に厳密に合い、マニフェストのどのフォルダの `<id>/<items>` の組とも一致せず、
 * 一覧の応答の `Date` と `LastModified` の差が猶予（[STALE_FILE_GRACE_PERIOD]）を過ぎたキーを、1 つずつ消す。
 *
 * 一覧で猶予を過ぎていたファイルを、あとから読んだマニフェストが参照していなければ、そのあとで参照されることは無い。そのため、
 * 途中でどれだけ長く止まっても、参照されているファイルは消さない。
 */
internal class StaleFileDeleter(
    private val store: ObjectStore,
    private val reader: TreeReader,
) {
    suspend fun delete(): DeleteStaleFilesResult {
        val listed = when (val result = store.list(foldersKeyPrefix(store.prefix))) {
            is ListObjectsResult.Listed -> result
            ListObjectsResult.Forbidden, is ListObjectsResult.Unknown, is ListObjectsResult.Failed ->
                return DeleteStaleFilesResult.Failed(listFailureOf(result))
        }
        return when (val read = reader.readManifest(useCache = false)) {
            is ManifestRead.Unusable -> DeleteStaleFilesResult.Failed(read.failure)
            is ManifestRead.Usable ->
                if (read.readOnly) {
                    DeleteStaleFilesResult.Failed(SyncFailure.ReadOnly(read.manifest.header.version, read.manifest.header.readableBy))
                } else {
                    deleteStale(read.manifest, listed.objects, listed.serverTime)
                }
        }
    }

    private suspend fun deleteStale(manifest: Manifest, objects: List<ListedObject>, serverTime: Instant): DeleteStaleFilesResult.Success {
        val referenced = referencedItemsFileKeys(store.prefix, manifest)
        val (shaped, untouched) = objects.partition { isItemsFileKey(it.key) }
        val unreferenced = shaped.filter { it.key !in referenced }
        val (stale, withinGrace) = unreferenced.partition { serverTime - it.lastModified > STALE_FILE_GRACE_PERIOD }
        val failures = stale.mapNotNull { failureOf(store.delete(it.key)) }
        return DeleteStaleFilesResult.Success(
            deleted = stale.size - failures.size,
            failed = failures.size,
            lastFailure = failures.lastOrNull(),
            untouched = untouched.size,
            withinGrace = withinGrace.size,
        )
    }

    /** `<プレフィックス>/folders/<UUID>/<UUID>.jsonl.gz` の形に厳密に合うキーか。 */
    private fun isItemsFileKey(key: String): Boolean =
        key.removePrefix(foldersKeyPrefix(store.prefix)).split('/').let { parts ->
            parts.size == 2 &&
                isUuidShape(parts[0]) &&
                parts[1].substringBefore('.').let { fileId ->
                    isUuidShape(fileId) && itemsFileKey(store.prefix, parts[0], fileId) == key
                }
        }

    /** 削除が失敗なら、短い説明。成功なら null。 */
    private fun failureOf(result: DeleteObjectResult): String? =
        when (result) {
            DeleteObjectResult.Success -> null
            DeleteObjectResult.Forbidden -> FORBIDDEN_DETAIL
            is DeleteObjectResult.Unknown -> result.detail
            is DeleteObjectResult.Failed -> result.detail
        }
}
