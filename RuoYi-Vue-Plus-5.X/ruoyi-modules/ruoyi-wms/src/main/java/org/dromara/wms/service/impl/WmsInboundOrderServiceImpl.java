package org.dromara.wms.service.impl;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.common.utils.InventoryKeys;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.*;
import org.dromara.wms.domain.bo.InboundLineBo;
import org.dromara.wms.domain.bo.InboundOrderCreateBo;
import org.dromara.wms.domain.vo.InboundOrderVo;
import org.dromara.wms.mapper.*;
import org.dromara.wms.redis.InventoryLuaExecutor;
import org.dromara.wms.redis.dto.ReserveItem;
import org.dromara.wms.redis.dto.ReserveLuaResult;
import org.dromara.wms.service.WmsInboundOrderService;
import org.redisson.api.RBucket;
import org.redisson.client.codec.StringCodec;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 入库管理服务 (建单 + 入库 + 上架)
 * <p>
 * 入库 = 反向链路: Redis available INCRBY (无超卖风险, 比 reserve 简单)。
 * 但仍需: 幂等(防重复入库) + flow(真源) + DB 一致性。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WmsInboundOrderServiceImpl implements WmsInboundOrderService {

    private final WmsInboundOrderMapper orderMapper;
    private final WmsInboundOrderItemMapper itemMapper;
    private final WmsInventoryMapper inventoryMapper;
    private final WmsInventoryDetailMapper inventoryDetailMapper;
    private final WmsInventoryFlowMapper flowMapper;
    private final InventoryLuaExecutor luaExecutor;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(InboundOrderCreateBo bo) {
        if (bo.getItems() == null || bo.getItems().isEmpty())
            throw new ServiceException("入库明细不能为空");
        WmsInboundOrder order = new WmsInboundOrder();
        order.setOrderNo("IN" + IdUtil.getSnowflakeNextIdStr());
        order.setBizNo(bo.getSourceOrderNo() != null ? bo.getSourceOrderNo() : order.getOrderNo());
        order.setOrderType(bo.getOrderType() != null ? bo.getOrderType() : "PURCHASE");
        order.setWarehouseId(bo.getWarehouseId());
        order.setOwnerId(bo.getOwnerId());
        order.setSupplierId(bo.getSupplierId());
        order.setSourceSystem(bo.getSourceSystem());
        order.setSourceOrderNo(bo.getSourceOrderNo());
        order.setOrderStatus(0);
        order.setTotalItemCount(bo.getItems().size());
        order.setTotalQty(bo.getItems().stream().mapToInt(InboundLineBo::getExpectQty).sum());
        orderMapper.insert(order);

        int line = 1;
        for (InboundLineBo item : bo.getItems()) {
            WmsInboundOrderItem entity = new WmsInboundOrderItem();
            entity.setOrderId(order.getId());
            entity.setOrderNo(order.getOrderNo());
            entity.setLineNo(line++);
            entity.setProductId(item.getProductId());
            entity.setSkuId(item.getSkuId());
            entity.setCategoryId(item.getCategoryId());
            entity.setGoodsStatus(item.getGoodsStatus());
            entity.setExpectQty(item.getExpectQty());
            entity.setReceivedQty(0);
            entity.setPutawayQty(0);
            entity.setItemStatus(0);
            entity.setBatchNo(item.getBatchNo());
            entity.setProductionDate(item.getProductionDate());
            entity.setExpiryDate(item.getExpiryDate());
            entity.setLocationId(item.getLocationId());
            itemMapper.insert(entity);
        }
        log.info("inbound order created, kv {} {}", LogKv.kv("orderNo", order.getOrderNo()), LogKv.kv("traceId", MDC.get("traceId")));
        return order.getId();
    }

    @Override
    public InboundOrderVo detail(Long id) {
        WmsInboundOrder order = orderMapper.selectById(id);
        if (order == null) throw new ServiceException("入库单不存在");
        InboundOrderVo vo = new InboundOrderVo();
        vo.setId(order.getId());
        vo.setOrderNo(order.getOrderNo());
        vo.setOrderType(order.getOrderType());
        vo.setWarehouseId(order.getWarehouseId());
        vo.setOwnerId(order.getOwnerId());
        vo.setOrderStatus(order.getOrderStatus());
        vo.setTotalItemCount(order.getTotalItemCount());
        vo.setTotalQty(order.getTotalQty());
        List<WmsInboundOrderItem> items = itemMapper.selectList(
            new LambdaQueryWrapper<WmsInboundOrderItem>()
                .eq(WmsInboundOrderItem::getOrderId, id).orderByAsc(WmsInboundOrderItem::getLineNo));
        vo.setItems(items.stream().map(it -> {
            InboundOrderVo.ItemVo iv = new InboundOrderVo.ItemVo();
            iv.setId(it.getId());
            iv.setLineNo(it.getLineNo());
            iv.setSkuId(it.getSkuId());
            iv.setExpectQty(it.getExpectQty());
            iv.setReceivedQty(it.getReceivedQty());
            iv.setItemStatus(it.getItemStatus());
            iv.setBatchNo(it.getBatchNo());
            iv.setLocationId(it.getLocationId());
            return iv;
        }).collect(Collectors.toList()));
        return vo;
    }

    @Override
    public void receive(Long orderId, String businessNo) {
        WmsInboundOrder order = orderMapper.selectById(orderId);
        if (order == null) throw new ServiceException("入库单不存在");
        if (order.getOrderStatus() != 0) throw new ServiceException("入库单状态非新建, 不能入库");

        List<WmsInboundOrderItem> items = itemMapper.selectList(
            new LambdaQueryWrapper<WmsInboundOrderItem>().eq(WmsInboundOrderItem::getOrderId, orderId));
        if (items.isEmpty()) throw new ServiceException("入库单无明细");

        // Lua: Redis available += (原子 INCRBY, 无超卖风险)
        List<ReserveItem> luaItems = items.stream()
            .map(it -> new ReserveItem(it.getSkuId(), it.getExpectQty()))
            .collect(Collectors.toList());
        InventoryKeys.Canonical canonical = InventoryKeys.build(luaItems);
        ReserveLuaResult lua = luaExecutor.executeInbound(
            canonical.keys(), String.valueOf(orderId), canonical.itemsJson());

        // DB: flow + inventory + inventory_detail + order status
        try {
            persistInbound(order, items, canonical, lua);
        } catch (Exception dbEx) {
            log.error("inbound DB fail, revert redis, kv {} err {}", LogKv.kv("orderId", orderId), dbEx.getMessage());
            safeRevertInbound(canonical.keys(), String.valueOf(orderId), canonical.itemsJson());
            throw new ServiceException("入库落库失败: " + dbEx.getMessage());
        }
        log.info("inbound receive done, kv {} {}", LogKv.kv("orderId", orderId), LogKv.kv("traceId", MDC.get("traceId")));
    }

    @Transactional(rollbackFor = Exception.class)
    public void persistInbound(WmsInboundOrder order, List<WmsInboundOrderItem> items,
                               InventoryKeys.Canonical canonical,
                               ReserveLuaResult lua) {
        Date now = new Date();
        var luaBySku = lua.getItems().stream()
            .collect(Collectors.toMap(ReserveLuaResult.Item::getSkuId, i -> i, (a, b) -> a));

        for (WmsInboundOrderItem item : items) {
            String skuKey = String.valueOf(item.getSkuId());
            ReserveLuaResult.Item delta = luaBySku.get(skuKey);
            int before = delta != null ? delta.getBefore() : 0;
            int after = delta != null ? delta.getAfter() : 0;
            int qty = item.getExpectQty();
            String goodsStatus = item.getGoodsStatus() != null ? item.getGoodsStatus() : "GOOD";

            // flow (INCREASE)
            WmsInventoryFlow flow = new WmsInventoryFlow();
            flow.setFlowNo("F" + IdUtil.getSnowflakeNextIdStr());
            flow.setBizNo(order.getOrderNo());
            flow.setBizType("INBOUND");
            flow.setOperationType("INCREASE");
            flow.setWarehouseId(order.getWarehouseId());
            flow.setOwnerId(order.getOwnerId());
            flow.setProductId(item.getProductId());
            flow.setSkuId(item.getSkuId());
            flow.setGoodsStatus(goodsStatus);
            flow.setChangeQty(qty);
            flow.setBeforeAvailableQty(before);
            flow.setAfterAvailableQty(after);
            flow.setBeforeTotalQty(before);
            flow.setAfterTotalQty(after);
            flow.setSourceOrderNo(order.getOrderNo());
            flowMapper.insert(flow);

            // inventory_detail
            WmsInventoryDetail detail = new WmsInventoryDetail();
            detail.setInventoryId(0L);
            detail.setWarehouseId(order.getWarehouseId());
            detail.setOwnerId(order.getOwnerId());
            detail.setProductId(item.getProductId());
            detail.setSkuId(item.getSkuId());
            detail.setLocationId(item.getLocationId() != null ? item.getLocationId() : 0L);
            detail.setBatchNo(item.getBatchNo());
            detail.setProductionDate(item.getProductionDate());
            detail.setExpiryDate(item.getExpiryDate());
            detail.setGoodsStatus(goodsStatus);
            detail.setTotalQty(qty);
            detail.setAvailableQty(qty);
            detail.setLockedQty(0);
            detail.setFrozenQty(0);
            detail.setOccupyStatus(1);
            detail.setVersion(0);
            detail.setStatus(1);
            inventoryDetailMapper.insert(detail);

            // wms_inventory (upsert)
            WmsInventory inv = inventoryMapper.selectOne(
                new LambdaQueryWrapper<WmsInventory>()
                    .eq(WmsInventory::getSkuId, item.getSkuId())
                    .eq(WmsInventory::getWarehouseId, order.getWarehouseId())
                    .eq(WmsInventory::getOwnerId, order.getOwnerId())
                    .last("LIMIT 1"));
            if (inv == null) {
                inv = new WmsInventory();
                inv.setWarehouseId(order.getWarehouseId());
                inv.setOwnerId(order.getOwnerId());
                inv.setProductId(item.getProductId());
                inv.setSkuId(item.getSkuId());
                inv.setGoodsStatus(goodsStatus);
                inv.setTotalQty(qty);
                inv.setAvailableQty(qty);
                inv.setLockedQty(0);
                inv.setFrozenQty(0);
                inv.setVersion(0);
                inv.setStatus(1);
                inventoryMapper.insert(inv);
            } else {
                inventoryMapper.update(null, new LambdaUpdateWrapper<WmsInventory>()
                    .eq(WmsInventory::getId, inv.getId())
                    .set(WmsInventory::getTotalQty, inv.getTotalQty() + qty)
                    .set(WmsInventory::getAvailableQty, inv.getAvailableQty() + qty)
                    .set(WmsInventory::getVersion, inv.getVersion() + 1));
            }

            // item status 0→1
            itemMapper.update(null, new LambdaUpdateWrapper<WmsInboundOrderItem>()
                .eq(WmsInboundOrderItem::getId, item.getId())
                .set(WmsInboundOrderItem::getReceivedQty, qty)
                .set(WmsInboundOrderItem::getItemStatus, 1));
        }

        // order status 0→1
        orderMapper.update(null, new LambdaUpdateWrapper<WmsInboundOrder>()
            .eq(WmsInboundOrder::getId, order.getId())
            .eq(WmsInboundOrder::getOrderStatus, 0)
            .set(WmsInboundOrder::getOrderStatus, 1));
    }

    @Override
    public void putaway(Long orderId, Long itemId, Long locationId) {
        WmsInboundOrderItem item = itemMapper.selectById(itemId);
        if (item == null) throw new ServiceException("入库明细不存在");
        if (item.getItemStatus() != 1) throw new ServiceException("明细未入库, 不能上架");
        itemMapper.update(null, new LambdaUpdateWrapper<WmsInboundOrderItem>()
            .eq(WmsInboundOrderItem::getId, itemId)
            .eq(WmsInboundOrderItem::getItemStatus, 1)
            .set(WmsInboundOrderItem::getLocationId, locationId)
            .set(WmsInboundOrderItem::getPutawayQty, item.getReceivedQty())
            .set(WmsInboundOrderItem::getItemStatus, 2));
        log.info("inbound putaway done, kv {} {}", LogKv.kv("itemId", itemId), LogKv.kv("locationId", locationId));
    }

    private void safeRevertInbound(List<String> keys, String orderId, String itemsJson) {
        try {
            List<ReserveItem> items = JSONUtil.toList(itemsJson, ReserveItem.class);
            for (ReserveItem it : items) {
                RBucket<String> bucket = luaExecutor.getRedissonClient()
                    .getBucket("stock:sku:" + it.getSkuId(), StringCodec.INSTANCE);
                String raw = bucket.get();
                int cur = (raw == null) ? 0 : Integer.parseInt(raw);
                bucket.set(String.valueOf(Math.max(0, cur - it.getQty())));
            }
        } catch (Exception e) {
            log.error("safeRevertInbound fail (对账兜底), kv {} err {}", LogKv.kv("orderId", orderId), e.getMessage());
        }
    }
}
