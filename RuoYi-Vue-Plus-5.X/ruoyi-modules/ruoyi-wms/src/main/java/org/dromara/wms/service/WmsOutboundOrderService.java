package org.dromara.wms.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsOutboundOrder;
import org.dromara.wms.domain.WmsOutboundOrderItem;
import org.dromara.wms.domain.bo.OutboundOrderCreateBo;
import org.dromara.wms.domain.vo.OutboundOrderVo;
import org.dromara.wms.mapper.WmsOutboundOrderItemMapper;
import org.dromara.wms.mapper.WmsOutboundOrderMapper;
import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 出库单查询/建单服务 (配套展示, 非核心交易)
 *
 * @author wms-ai
 */
@RequiredArgsConstructor
@org.springframework.stereotype.Service
public class WmsOutboundOrderService {

    private final WmsOutboundOrderMapper orderMapper;
    private final WmsOutboundOrderItemMapper itemMapper;

    public TableDataInfo<WmsOutboundOrder> list(Integer pageNum, Integer pageSize, String orderNo, Integer orderStatus, Long warehouseId) {
        Page<WmsOutboundOrder> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsOutboundOrder> qw = new LambdaQueryWrapper<>();
        qw.like(orderNo != null && !orderNo.isBlank(), WmsOutboundOrder::getOrderNo, orderNo);
        qw.eq(orderStatus != null, WmsOutboundOrder::getOrderStatus, orderStatus);
        qw.eq(warehouseId != null, WmsOutboundOrder::getWarehouseId, warehouseId);
        qw.orderByDesc(WmsOutboundOrder::getCreateTime);
        return TableDataInfo.build(orderMapper.selectPage(page, qw));
    }

    public OutboundOrderVo detail(Long id) {
        WmsOutboundOrder order = orderMapper.selectById(id);
        if (order == null) return null;
        OutboundOrderVo vo = new OutboundOrderVo();
        BeanUtils.copyProperties(order, vo);
        List<WmsOutboundOrderItem> items = itemMapper.selectList(
            new LambdaQueryWrapper<WmsOutboundOrderItem>().eq(WmsOutboundOrderItem::getOrderId, id));
        vo.setItems(items.stream().map(it -> {
            OutboundOrderVo.ItemVo iv = new OutboundOrderVo.ItemVo();
            BeanUtils.copyProperties(it, iv);
            return iv;
        }).collect(Collectors.toList()));
        return vo;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long create(OutboundOrderCreateBo bo) {
        WmsOutboundOrder order = new WmsOutboundOrder();
        String orderNo = "ON" + IdUtil.getSnowflakeNextIdStr();
        order.setOrderNo(orderNo);
        order.setBizNo(orderNo);
        order.setOrderType(bo.getOrderType() != null ? bo.getOrderType() : "SALE");
        order.setWarehouseId(bo.getWarehouseId());
        order.setOwnerId(bo.getOwnerId());
        order.setCustomerId(bo.getCustomerId());
        order.setSourceSystem(bo.getSourceSystem());
        order.setSourceOrderNo(bo.getSourceOrderNo());
        order.setOrderStatus(0);
        order.setTotalItemCount(bo.getItems().size());
        order.setTotalQty(bo.getItems().stream().mapToInt(OutboundOrderCreateBo.OutboundItemBo::getRequestQty).sum());
        order.setPreOccupySuccess(0);
        orderMapper.insert(order);
        int line = 1;
        for (OutboundOrderCreateBo.OutboundItemBo ib : bo.getItems()) {
            WmsOutboundOrderItem item = new WmsOutboundOrderItem();
            item.setOrderId(order.getId());
            item.setOrderNo(orderNo);
            item.setLineNo(line++);
            item.setProductId(ib.getProductId());
            item.setSkuId(ib.getSkuId());
            item.setCategoryId(ib.getCategoryId());
            item.setGoodsStatus(ib.getGoodsStatus());
            item.setRequestQty(ib.getRequestQty());
            item.setBatchNo(ib.getBatchNo());
            item.setItemStatus(0);
            itemMapper.insert(item);
        }
        return order.getId();
    }
}
