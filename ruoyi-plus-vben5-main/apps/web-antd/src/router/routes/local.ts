import type { RouteRecordStringComponent } from '@vben/types';

import { $t } from '@vben/locales';

const {
  version,
  // vite inject-metadata 插件注入的全局变量
} = __VBEN_ADMIN_METADATA__ || {};

/**
 * 该文件放非后台返回的路由 比如个人中心 等需要跳转显示的页面
 * 也可以直接在菜单管理配置
 */
const localRoutes: RouteRecordStringComponent[] = [
  {
    component: '/_core/profile/index',
    meta: {
      icon: 'mingcute:profile-line',
      title: $t('ui.widgets.profile'),
      hideInMenu: true,
      requireHomeRedirect: true,
    },
    name: 'Profile',
    path: '/profile',
  },
];

/**
 * 这里放本地路由
 */
export const localMenuList: RouteRecordStringComponent[] = [
  {
    component: 'BasicLayout',
    meta: {
      order: -1,
      title: 'page.dashboard.title',
      // 不使用基础布局（仅在顶级生效）
      noBasicLayout: true,
    },
    name: 'Dashboard',
    path: '/',
    redirect: '/analytics',
    children: [
      {
        name: 'Analytics',
        path: '/analytics',
        component: '/dashboard/analytics/index',
        meta: {
          affixTab: true,
          title: 'page.dashboard.analytics',
        },
      },
      {
        name: 'Workspace',
        path: '/workspace',
        component: '/dashboard/workspace/index',
        meta: {
          title: 'page.dashboard.workspace',
        },
      },
      {
        name: 'VbenDocument',
        path: '/vben-admin/document',
        component: 'IFrameView',
        meta: {
          icon: 'lucide:book-open-text',
          iframeSrc: 'https://dapdap.top',
          keepAlive: true,
          title: $t('demos.vben.document'),
        },
      },
      {
        name: 'V5UpdateLog',
        path: '/changelog',
        component: '/演示使用自行删除/changelog/index',
        meta: {
          icon: 'lucide:book-open-text',
          keepAlive: true,
          title: '更新记录',
          badge: `当前: ${version}`,
          badgeVariants: 'bg-primary',
        },
      },
    ],
  },
  {
    component: '/_core/about/index',
    meta: {
      icon: 'lucide:copyright',
      order: 9999,
      title: $t('demos.vben.about'),
    },
    name: 'About',
    path: '/vben-admin/about',
  },
  {
    component: 'BasicLayout',
    meta: {
      icon: 'lucide:database',
      order: 5,
      title: '基础数据',
    },
    name: 'WmsBase',
    path: '/wms-base',
    redirect: '/wms-base/warehouse',
    children: [
      { name: 'WmsWarehouse', path: '/wms-base/warehouse', component: '/wms/warehouse/index', meta: { icon: 'lucide:warehouse', title: '仓库' } },
      { name: 'WmsArea', path: '/wms-base/area', component: '/wms/area/index', meta: { icon: 'lucide:layout-grid', title: '库区' } },
      { name: 'WmsLocation', path: '/wms-base/location', component: '/wms/location/index', meta: { icon: 'lucide:map-pin', title: '库位' } },
      { name: 'WmsProductCategory', path: '/wms-base/product-category', component: '/wms/product-category/index', meta: { icon: 'lucide:folder-tree', title: '货品分类' } },
      { name: 'WmsProduct', path: '/wms-base/product', component: '/wms/product/index', meta: { icon: 'lucide:package', title: '货品' } },
      { name: 'WmsSku', path: '/wms-base/sku', component: '/wms/sku/index', meta: { icon: 'lucide:barcode', title: 'SKU' } },
    ],
  },
  {
    component: 'BasicLayout',
    meta: {
      icon: 'lucide:warehouse',
      order: 10,
      title: 'WMS 仓储',
    },
    name: 'Wms',
    path: '/wms',
    redirect: '/wms/outbound',
    children: [
      {
        name: 'WmsOutbound',
        path: '/wms/outbound',
        component: '/wms/outbound/index',
        meta: {
          icon: 'lucide:package-open',
          title: '出库单',
        },
      },
      {
        name: 'WmsInbound',
        path: '/wms/inbound',
        component: '/wms/inbound/index',
        meta: {
          icon: 'lucide:package-plus',
          title: '入库单',
        },
      },
      {
        name: 'WmsOutboundDetail',
        path: '/wms/outbound/:id',
        component: '/wms/outbound/detail',
        meta: {
          hideInMenu: true,
          title: '出库单详情',
          activePath: '/wms/outbound',
        },
      },
      {
        name: 'WmsReservation',
        path: '/wms/reservation',
        component: '/wms/reservation/index',
        meta: {
          icon: 'lucide:lock',
          title: '预占记录',
        },
      },
      {
        name: 'WmsInventory',
        path: '/wms/inventory',
        component: '/wms/inventory/index',
        meta: {
          icon: 'lucide:boxes',
          title: '库存查询',
        },
      },
      {
        name: 'WmsInventoryDetail',
        path: '/wms/inventory-detail',
        component: '/wms/inventory-detail/index',
        meta: {
          icon: 'lucide:layers',
          title: '库存明细',
        },
      },
      {
        name: 'WmsWave',
        path: '/wms/wave',
        component: '/wms/wave/index',
        meta: {
          icon: 'lucide:waves',
          title: '波次管理',
        },
      },
    ],
  },
  ...localRoutes,
];
