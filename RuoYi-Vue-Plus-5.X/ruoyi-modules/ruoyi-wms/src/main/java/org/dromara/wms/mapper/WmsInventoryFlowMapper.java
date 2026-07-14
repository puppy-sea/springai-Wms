package org.dromara.wms.mapper;

import org.apache.ibatis.annotations.Param;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.wms.domain.WmsInventoryFlow;

import java.util.Date;
import java.util.List;

/**
 * 库存流水 Mapper (单向追加, 仅 INSERT + 只读查询)
 *
 * @author wms-ai
 */
public interface WmsInventoryFlowMapper extends BaseMapperPlus<WmsInventoryFlow, WmsInventoryFlow> {

    /**
     * 对账用: 取最近(>=since)每个 sku 的最新一条 flow(after_available 为期望真值)
     */
    List<WmsInventoryFlow> selectLatestPerSku(@Param("since") Date since);

}
