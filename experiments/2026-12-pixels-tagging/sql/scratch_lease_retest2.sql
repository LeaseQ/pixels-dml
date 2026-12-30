CREATE TABLE pixels.e2e68_lease_retest2_20261121 (
  id BIGINT, cap_time TIMESTAMP(3), dim_1 INTEGER, dim_2 INTEGER, dim_3 INTEGER,
  dim_4 DECIMAL(38,2), dim_5 DECIMAL(38,2), dim_6 DECIMAL(38,2),
  tag_1_type VARCHAR(10), tag_2_type VARCHAR(10), tag_3_type VARCHAR(10), tag_4_type VARCHAR(10), tag_5_type VARCHAR(10), tag_6_type VARCHAR(10), tag_7_type VARCHAR(10), tag_8_type VARCHAR(10), tag_9_type VARCHAR(10), tag_10_type VARCHAR(10), tag_11_type VARCHAR(10), tag_12_type VARCHAR(10), tag_13_type VARCHAR(10), tag_14_type VARCHAR(10), tag_15_type VARCHAR(10), tag_16_type VARCHAR(10), tag_17_type VARCHAR(10), tag_18_type VARCHAR(10), tag_19_type VARCHAR(10), tag_20_type VARCHAR(10), tag_21_type VARCHAR(10), tag_22_type VARCHAR(10), tag_23_type VARCHAR(10), tag_24_type VARCHAR(10), tag_25_type VARCHAR(10), tag_26_type VARCHAR(10), tag_27_type VARCHAR(10), tag_28_type VARCHAR(10), tag_29_type VARCHAR(10), tag_30_type VARCHAR(10),
  tag_1_para DECIMAL(18,4), tag_2_para DECIMAL(18,4), tag_3_para DECIMAL(18,4), tag_4_para DECIMAL(18,4), tag_5_para DECIMAL(18,4), tag_6_para DECIMAL(18,4), tag_7_para DECIMAL(18,4), tag_8_para DECIMAL(18,4), tag_9_para DECIMAL(18,4), tag_10_para DECIMAL(18,4), tag_11_para DECIMAL(18,4), tag_12_para DECIMAL(18,4), tag_13_para DECIMAL(18,4), tag_14_para DECIMAL(18,4), tag_15_para DECIMAL(18,4), tag_16_para DECIMAL(18,4), tag_17_para DECIMAL(18,4), tag_18_para DECIMAL(18,4), tag_19_para DECIMAL(18,4), tag_20_para DECIMAL(18,4), tag_21_para DECIMAL(18,4), tag_22_para DECIMAL(18,4), tag_23_para DECIMAL(18,4), tag_24_para DECIMAL(18,4), tag_25_para DECIMAL(18,4), tag_26_para DECIMAL(18,4), tag_27_para DECIMAL(18,4), tag_28_para DECIMAL(18,4), tag_29_para DECIMAL(18,4), tag_30_para DECIMAL(18,4)
) WITH (
  storage = 'file',
  paths = 'file:///home/pixels/validation-million-update/rebuild-data/e2e68_lease_retest2_20261121/v-0-compact;file:///home/pixels/validation-million-update/rebuild-data/e2e68_lease_retest2_20261121/v-0-ordered',
  pk = 'id',
  pk_scheme = 'rocksdb'
);
