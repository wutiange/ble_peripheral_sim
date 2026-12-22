import { useEffect, useId, useRef, useState, type PointerEvent } from 'react'
import { Button, Popconfirm, Popover } from 'antd'
import {
    ApiOutlined,
    DeleteOutlined,
    LoadingOutlined,
    PlayCircleOutlined,
    RightOutlined,
    StopOutlined,
} from '@ant-design/icons'
import type { InstalledPlugin } from './types'
import { pluginAssetUrl } from './lib/pluginRuntime'

interface PluginListItemProps {
    plugin: InstalledPlugin
    canOpen: boolean
    loading: boolean
    canChangeActivation: boolean
    activationPending: boolean
    canDelete: boolean
    deleting: boolean
    onOpen: () => void
    onToggleActivation: () => void
    onDelete: () => void
}

export function PluginListItem({
    plugin,
    canOpen,
    loading,
    canChangeActivation,
    activationPending,
    canDelete,
    deleting,
    onOpen,
    onToggleActivation,
    onDelete,
}: PluginListItemProps) {
    const descriptionId = useId()
    const descriptionRef = useRef<HTMLParagraphElement>(null)
    const popupRef = useRef<HTMLDivElement>(null)
    const press = useRef<{ timer: number; x: number; y: number } | null>(null)
    const suppressOpen = useRef(false)
    const [descriptionOpen, setDescriptionOpen] = useState(false)

    function cancelPress() {
        if (press.current === null) return
        window.clearTimeout(press.current.timer)
        press.current = null
    }

    useEffect(() => () => {
        if (press.current !== null) window.clearTimeout(press.current.timer)
    }, [])

    useEffect(() => {
        if (!descriptionOpen) return

        function dismissOutside(event: Event) {
            if (event.target instanceof Node && popupRef.current?.contains(event.target)) return
            setDescriptionOpen(false)
        }

        function dismissOnEscape(event: KeyboardEvent) {
            if (event.key === 'Escape') setDescriptionOpen(false)
        }

        document.addEventListener('pointerdown', dismissOutside, true)
        document.addEventListener('scroll', dismissOutside, true)
        document.addEventListener('keydown', dismissOnEscape)
        return () => {
            document.removeEventListener('pointerdown', dismissOutside, true)
            document.removeEventListener('scroll', dismissOutside, true)
            document.removeEventListener('keydown', dismissOnEscape)
        }
    }, [descriptionOpen])

    function descriptionIsTruncated() {
        const description = descriptionRef.current
        return description !== null && description.scrollWidth > description.clientWidth
    }

    function startPress(event: PointerEvent<HTMLButtonElement>) {
        if (!event.isPrimary) return
        suppressOpen.current = false
        if (event.pointerType !== 'touch' || !descriptionIsTruncated()) return

        const timer = window.setTimeout(() => {
            press.current = null
            suppressOpen.current = true
            setDescriptionOpen(true)
        }, 450)
        press.current = { timer, x: event.clientX, y: event.clientY }
    }

    function trackPress(event: PointerEvent<HTMLButtonElement>) {
        const start = press.current
        if (event.isPrimary && start !== null && Math.hypot(event.clientX - start.x, event.clientY - start.y) > 10) {
            cancelPress()
        }
    }

    const activationLabel = plugin.active ? '停用插件' : '激活插件'
    const openLabel = `打开插件：${plugin.name}`

    return (
        <div className={plugin.active ? 'plugin-item plugin-item--active' : 'plugin-item'} role="listitem">
            <div className="plugin-item-info">
                <div className="panel-symbol" aria-hidden="true">
                    {plugin.icon
                        ? <img className="plugin-icon" src={pluginAssetUrl(plugin, plugin.icon)} alt="" />
                        : <ApiOutlined />}
                </div>
                <h3>{plugin.name}</h3>
                {plugin.version && (
                    <span className="plugin-version">v{plugin.version}</span>
                )}
                {plugin.active && (
                    <span className="plugin-active-label">
                        {loading ? <LoadingOutlined /> : <span className="status-dot" aria-hidden="true" />}
                        {loading ? '加载中' : '已激活'}
                    </span>
                )}
                {plugin.compatible === false && (
                    <Popover
                        trigger="click"
                        content={
                            <div className="plugin-compatibility-message">
                                {plugin.compatibilityError || '请重新打包并安装兼容版本。'}
                            </div>
                        }
                    >
                        <Button className="plugin-compatibility-button" type="text" size="small">
                            不兼容
                        </Button>
                    </Popover>
                )}
            </div>
            <div className="plugin-item-bottom">
                {plugin.description && (
                    <Popover
                        trigger={[]}
                        open={descriptionOpen}
                        placement="bottomLeft"
                        content={
                            <div ref={popupRef} className="plugin-description-popup">
                                {plugin.description}
                            </div>
                        }
                    >
                        <p className="plugin-description" id={descriptionId} ref={descriptionRef}>
                            {plugin.description}
                        </p>
                    </Popover>
                )}
                <div className="plugin-item-actions">
                    <Button
                        className="plugin-action-button"
                        icon={plugin.active ? <StopOutlined /> : <PlayCircleOutlined />}
                        loading={activationPending}
                        disabled={!canChangeActivation || (!plugin.active && plugin.compatible === false)}
                        aria-label={`${activationLabel}：${plugin.name}`}
                        title={activationLabel}
                        onClick={onToggleActivation}
                    />
                    <Popconfirm
                        title="删除插件？"
                        description="插件文件将从手机本地移除。"
                        okText="删除"
                        cancelText="取消"
                        okButtonProps={{ danger: true }}
                        onConfirm={onDelete}
                    >
                        <Button
                            className="plugin-action-button"
                            type="text"
                            danger
                            icon={<DeleteOutlined />}
                            loading={deleting}
                            disabled={!canDelete}
                            aria-label={`删除插件：${plugin.name}`}
                            title="删除插件"
                        />
                    </Popconfirm>
                    <Button
                        className="plugin-open-button"
                        type="text"
                        icon={<RightOutlined />}
                        aria-label={openLabel}
                        aria-disabled={!canOpen}
                        aria-describedby={plugin.description ? descriptionId : undefined}
                        tabIndex={canOpen || plugin.description ? 0 : -1}
                        title={plugin.description || plugin.name}
                        onPointerDown={startPress}
                        onPointerMove={trackPress}
                        onPointerUp={cancelPress}
                        onPointerCancel={cancelPress}
                        onPointerLeave={cancelPress}
                        onContextMenu={(event) => {
                            if (press.current !== null || suppressOpen.current) event.preventDefault()
                        }}
                        onFocus={(event) => {
                            if (event.currentTarget.matches(':focus-visible') && descriptionIsTruncated()) {
                                setDescriptionOpen(true)
                            }
                        }}
                        onBlur={() => setDescriptionOpen(false)}
                        onClick={(event) => {
                            if (event.detail > 0 && suppressOpen.current) {
                                suppressOpen.current = false
                                return
                            }
                            if (canOpen) onOpen()
                        }}
                    />
                </div>
            </div>
        </div>
    )
}
