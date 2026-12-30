-- RECONSTRUCTED, NOT THE ORIGINAL REMOTE SQL.
-- Basis: RFC_UPDATE_100M_FULL_BASELINE_20261228.md and
-- runtime/update-100m-formal-20261228.log.
-- The formal run used 100 disjoint batches of 1,000,000 rows. Every batch
-- set all 30 tag_N_type columns to 'BASELINE_1' and all 30 tag_N_para
-- columns to DECIMAL '3.1400'.
-- Replace :batch_start and :batch_end with the inclusive id range for one
-- batch before execution.

UPDATE pixels.baseline_1b.insert_then_update_100m_formal_20261228
SET
  tag_1_type = 'BASELINE_1', tag_2_type = 'BASELINE_1', tag_3_type = 'BASELINE_1',
  tag_4_type = 'BASELINE_1', tag_5_type = 'BASELINE_1', tag_6_type = 'BASELINE_1',
  tag_7_type = 'BASELINE_1', tag_8_type = 'BASELINE_1', tag_9_type = 'BASELINE_1',
  tag_10_type = 'BASELINE_1', tag_11_type = 'BASELINE_1', tag_12_type = 'BASELINE_1',
  tag_13_type = 'BASELINE_1', tag_14_type = 'BASELINE_1', tag_15_type = 'BASELINE_1',
  tag_16_type = 'BASELINE_1', tag_17_type = 'BASELINE_1', tag_18_type = 'BASELINE_1',
  tag_19_type = 'BASELINE_1', tag_20_type = 'BASELINE_1', tag_21_type = 'BASELINE_1',
  tag_22_type = 'BASELINE_1', tag_23_type = 'BASELINE_1', tag_24_type = 'BASELINE_1',
  tag_25_type = 'BASELINE_1', tag_26_type = 'BASELINE_1', tag_27_type = 'BASELINE_1',
  tag_28_type = 'BASELINE_1', tag_29_type = 'BASELINE_1', tag_30_type = 'BASELINE_1',
  tag_1_para = DECIMAL '3.1400', tag_2_para = DECIMAL '3.1400', tag_3_para = DECIMAL '3.1400',
  tag_4_para = DECIMAL '3.1400', tag_5_para = DECIMAL '3.1400', tag_6_para = DECIMAL '3.1400',
  tag_7_para = DECIMAL '3.1400', tag_8_para = DECIMAL '3.1400', tag_9_para = DECIMAL '3.1400',
  tag_10_para = DECIMAL '3.1400', tag_11_para = DECIMAL '3.1400', tag_12_para = DECIMAL '3.1400',
  tag_13_para = DECIMAL '3.1400', tag_14_para = DECIMAL '3.1400', tag_15_para = DECIMAL '3.1400',
  tag_16_para = DECIMAL '3.1400', tag_17_para = DECIMAL '3.1400', tag_18_para = DECIMAL '3.1400',
  tag_19_para = DECIMAL '3.1400', tag_20_para = DECIMAL '3.1400', tag_21_para = DECIMAL '3.1400',
  tag_22_para = DECIMAL '3.1400', tag_23_para = DECIMAL '3.1400', tag_24_para = DECIMAL '3.1400',
  tag_25_para = DECIMAL '3.1400', tag_26_para = DECIMAL '3.1400', tag_27_para = DECIMAL '3.1400',
  tag_28_para = DECIMAL '3.1400', tag_29_para = DECIMAL '3.1400', tag_30_para = DECIMAL '3.1400'
WHERE id BETWEEN :batch_start AND :batch_end;
