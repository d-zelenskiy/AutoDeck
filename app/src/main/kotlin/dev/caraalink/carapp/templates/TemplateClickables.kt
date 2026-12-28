@file:Suppress("DEPRECATION") // PlaceListNavigation/RoutePreview/Map/Menu templates still use deprecated APIs

package dev.caraalink.carapp.templates

import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarText
import androidx.car.app.model.Chip
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.Header
import androidx.car.app.model.Item
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.LongMessageTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.OnClickDelegate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.car.app.model.signin.ProviderSignInMethod
import androidx.car.app.model.signin.SignInTemplate
import androidx.car.app.navigation.model.MapTemplate
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import java.util.Collections
import java.util.IdentityHashMap

/** One clickable control extracted from a hosted app's template, with its visible label. */
internal data class ClickableItem(val label: String, val delegate: OnClickDelegate)

/**
 * Extracts clickable items (label + OnClickDelegate) from the templates a navigation app can
 * show while handling a `geo:` place request: rows/grid tiles/chips, header and strip actions,
 * pane buttons, and the route preview's navigate button. Titles are preferred over secondary
 * text; blank labels and missing/duplicate delegates are skipped. Dynamic SectionedItemTemplate
 * items live behind an async ListDelegate and are not included.
 */
internal object TemplateClickables {
    fun extract(template: Template): List<ClickableItem> {
        val collector = Collector()
        collector.template(template)
        return collector.items
    }
}

private class Collector {
    val items = ArrayList<ClickableItem>()
    private val seen = Collections.newSetFromMap(IdentityHashMap<OnClickDelegate, Boolean>())

    fun template(template: Template?) {
        when (template) {
            is ListTemplate -> {
                addHeader(template.header, template.headerAction, template.actionStrip)
                addItemList(template.singleList)
                template.sectionedLists.forEach { addItemList(it.itemList) }
                template.actions.forEach(::addAction)
            }
            is GridTemplate -> {
                addHeader(template.header, template.headerAction, template.actionStrip)
                addItemList(template.singleList)
                template.actions.forEach(::addAction)
            }
            is PaneTemplate -> {
                addHeader(template.header, template.headerAction, template.actionStrip)
                addPane(template.pane)
            }
            is MessageTemplate -> {
                addHeader(template.header, template.headerAction, template.actionStrip)
                template.actions.forEach(::addAction)
            }
            is LongMessageTemplate -> {
                addHeader(null, template.headerAction, template.actionStrip)
                template.actions.forEach(::addAction)
            }
            is SearchTemplate -> {
                addHeader(null, template.headerAction, template.actionStrip)
                addItemList(template.itemList)
            }
            is SignInTemplate -> {
                addHeader(null, template.headerAction, template.actionStrip)
                template.actions.forEach(::addAction)
                (template.signInMethod as? ProviderSignInMethod)?.let { addAction(it.action) }
            }
            is TabTemplate -> {
                addAction(template.headerAction)
                template.tabContents?.template?.let(::template)
            }
            is SectionedItemTemplate -> {
                addHeader(template.header, null, null)
                template.actions.forEach(::addAction)
            }
            is NavigationTemplate -> {
                addStrip(template.actionStrip)
                addStrip(template.mapActionStrip)
            }
            is MapWithContentTemplate -> {
                addStrip(template.actionStrip)
                addStrip(template.mapController?.mapActionStrip)
                template.contentTemplate?.let(::template)
            }
            is PlaceListMapTemplate -> {
                addHeader(null, template.headerAction, template.actionStrip)
                addItemList(template.itemList)
            }
            is PlaceListNavigationTemplate -> {
                addHeader(template.header, template.headerAction, template.actionStrip)
                addStrip(template.mapActionStrip)
                addItemList(template.itemList)
            }
            is RoutePreviewNavigationTemplate -> {
                addHeader(template.header, template.headerAction, template.actionStrip)
                addStrip(template.mapActionStrip)
                addItemList(template.itemList)
                addAction(template.navigateAction)
            }
            is MapTemplate -> {
                addHeader(template.header, null, template.actionStrip)
                addStrip(template.mapController?.mapActionStrip)
                addPane(template.pane)
                addItemList(template.itemList)
            }
            else -> Unit
        }
    }

    private fun addHeader(header: Header?, deprecatedAction: Action?, strip: ActionStrip?) {
        addAction(header?.startHeaderAction ?: deprecatedAction)
        val headerEnd = header?.endHeaderActions.orEmpty()
        headerEnd.forEach(::addAction)
        val stripActions = strip?.actions.orEmpty()
        for (action in stripActions) {
            if (headerEnd.none { sameHeaderAction(it, action) }) addAction(action)
        }
    }

    private fun addStrip(strip: ActionStrip?) {
        strip?.actions?.forEach(::addAction)
    }

    private fun addPane(pane: Pane?) {
        if (pane == null) return
        pane.rows.forEach(::addRow)
        pane.actions.forEach(::addAction)
    }

    private fun addItemList(list: ItemList?) {
        list?.items?.forEach { item ->
            when (item) {
                is Row -> addRow(item)
                is GridItem -> add(gridItemLabel(item), item.onClickDelegate)
                is Chip -> add(item.title, item.onClickDelegate)
                else -> Unit
            }
        }
    }

    private fun addRow(row: Row) {
        if (!row.isEnabled) return
        val label = firstLabel(
            row.title,
            row.texts.firstOrNull(),
            row.metadata?.place?.marker?.label,
        )
        add(label, row.onClickDelegate)
        row.actions.forEach(::addAction)
    }

    private fun addAction(action: Action?) {
        if (action == null || !action.isEnabled) return
        add(action.title, action.onClickDelegate)
    }

    private fun gridItemLabel(item: GridItem): String = firstLabel(item.title, item.text)

    private fun firstLabel(vararg texts: CarText?): String =
        texts.asSequence().mapNotNull { it?.plain()?.trim()?.takeIf(String::isNotEmpty) }.firstOrNull().orEmpty()

    private fun add(label: CarText?, delegate: OnClickDelegate?) = add(label?.plain(), delegate)

    private fun add(label: String?, delegate: OnClickDelegate?) {
        if (delegate == null) return
        val text = label?.trim().orEmpty()
        if (text.isEmpty()) return
        if (!seen.add(delegate)) return
        items += ClickableItem(text, delegate)
    }
}
