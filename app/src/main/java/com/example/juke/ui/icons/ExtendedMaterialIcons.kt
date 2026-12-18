package com.example.juke.ui.icons

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.example.juke.R

/** Material icons outside the core library that JUKES actually uses. */
internal object ExtendedMaterialIcons {
    val AddPhotoAlternate: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_filled_add_photo_alternate)

    val AutoAwesome: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_rounded_auto_awesome)

    val BatterySaver: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_rounded_battery_saver)

    val BlockFilled: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_filled_block)

    val BlockOutlined: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_outlined_block)

    val BugReport: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_rounded_bug_report)

    val CloudSync: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_rounded_cloud_sync)

    val Group: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_filled_group)

    val History: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_filled_history)

    val Public: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_filled_public)

    val RemoveCircleOutline: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_filled_remove_circle_outline)

    val SearchOff: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_outlined_search_off)

    val Speed: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_outlined_speed)

    val SystemUpdate: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_filled_system_update)

    val Timer: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_outlined_timer)

    val Translate: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_outlined_translate)

    val VolumeOffRounded: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_rounded_volume_off)

    val VolumeUpFilled: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_filled_volume_up)

    val VolumeUpRounded: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.ic_material_rounded_volume_up)
}
