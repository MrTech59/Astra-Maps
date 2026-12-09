package com.astramaps.app.data.packs

import com.astramaps.app.data.local.entity.InstalledPackEntity
import com.astramaps.app.data.local.entity.InstalledRoutingCellEntity

/**
 * The installed-pack registry, behind a seam so [PackManager]'s decisions run
 * in host-side JVM tests against an in-memory fake, while production talks to
 * Room.
 */
interface PackRepository {

    suspend fun pack(packId: String): InstalledPackEntity?

    suspend fun cellsForPack(packId: String): List<InstalledRoutingCellEntity>

    /** Atomically replaces the pack row and its cell rows. */
    suspend fun replacePack(pack: InstalledPackEntity, cells: List<InstalledRoutingCellEntity>)

    suspend fun upsertRoutingCell(cell: InstalledRoutingCellEntity)

    /** Deletes the pack row; its cell rows go with it (Room `CASCADE`). */
    suspend fun deletePack(packId: String)
}

class RoomPackRepository(
    private val dao: com.astramaps.app.data.local.PackDao,
) : PackRepository {

    override suspend fun pack(packId: String): InstalledPackEntity? = dao.pack(packId)

    override suspend fun cellsForPack(packId: String): List<InstalledRoutingCellEntity> =
        dao.cellsForPack(packId)

    override suspend fun replacePack(pack: InstalledPackEntity, cells: List<InstalledRoutingCellEntity>) =
        dao.replacePack(pack, cells)

    override suspend fun upsertRoutingCell(cell: InstalledRoutingCellEntity) =
        dao.upsertRoutingCell(cell)

    override suspend fun deletePack(packId: String) = dao.deletePack(packId)
}
