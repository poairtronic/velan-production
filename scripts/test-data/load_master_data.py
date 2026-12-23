#!/usr/bin/env python3
"""
Re-runnable loader for test master data: parameters -> operations -> process templates.
Calls the app's REST APIs only (no direct SQL).

Environment variables (never printed or saved):
  API_BASE_URL    Default: http://localhost:8080
  ADMIN_LOGIN     Login username/email (also checks ADMIN_USERNAME, API_USERNAME)
  ADMIN_PASSWORD  Login password (also checks API_PASSWORD)
"""

import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

# ---------------------------------------------------------------------------
# Embedded source data from Export_Parameters_*.xlsx (rows 6-195, excl.
# "Do not show" rows Priority & Product Category) and
# Export_ProcessTemplates_*.xlsx (rows 6-117, excl. row 71 "helo").
# ---------------------------------------------------------------------------

PARAMETERS = [
    # (Name, Text, Type, Optional, Possible values)
    ("APG_CH_JET HOLE DEPTH_001", "ENTER THE JET HOLE DEPTH 1", "Numeric", "No", ""),
    ("APG_CH_JET HOLE DEPTH_002", "ENTER THE JET HOLE DEPTH 2", "Numeric", "No", ""),
    ("APG_CH_JET HOLE REMING SIZE_001", "ENTER THE JET HOLE REMING SIZE 1", "Numeric", "No", ""),
    ("APG_CH_JET HOLE REMING SIZE_002", "ENTER THE JET HOLE REMING SIZE 002", "Numeric", "No", ""),
    ("APG_CH_JET POSITION_001", "ENTER THE JET POSITION 1", "Numeric", "No", ""),
    ("APG_CH_JET POSITION_002", "ENTER THE JET POSITION 2", "Numeric", "No", ""),
    ("APG_CH_JET SIZE_001", "ENTER THE JET SIZE 1", "Numeric", "No", ""),
    ("APG_CH_JET SIZE_002", "ENTER THE JET SIZE 2", "Numeric", "No", ""),
    ("APG_JET RES", "ENTER THE JET RES VALUE", "Numeric", "No", ""),
    ("APG_OD_CG", "ENTER THE OD VALUE", "Numeric", "No", ""),
    ("APG_OD_TURNING", "ENTER THE OD", "Numeric", "No", ""),
    ("APG_PLUG LENGTH_TURNING", "ENTER THE PLUG LENGHT", "Numeric", "No", ""),
    ("APG_SD_AIR HOLE DEPTH", "AIR HOLE DEPTH", "Numeric", "No", ""),
    ("APG_SD_JET POSITION_001", "ENTER THE JET SIZE VALUE", "Numeric", "No", ""),
    ("APG_SD_JET POSITION_002", "ENTER THE JET POSITION 002", "Numeric", "No", ""),
    ("APG_SD_JET SIZE_001", "ENTER THE JET SIZE", "Numeric", "No", ""),
    ("APG_SD_JET SIZE_002", "ENTER THE JET SIZE 002", "Numeric", "No", ""),
    ("BLK ENSURE UNIFORM ALL APG", "ENSURE UNIFORM BLK NO PEEL OFF FROM SURFACE", "Single select", "No", "OK, NOT OK"),
    ("BLK ENSURE UNIFORM ALL SPG", "ENSURE UNIFORM BLK NO PEEL OFF FROM SURFACE", "Single select", "No", "YES, NO"),
    ("BORING_CHAMFERING_ARG_002", "CHECK CHAMFERING IS 1X45", "Single select", "No", "YES, NO"),
    ("BORING_CHAMFERING_ARG_VBM_002", "CHECK CHAMFERING IS 1X45", "Single select", "No", "YES, NO"),
    ("BORING_ID_ARG_001", "ENTER THE ID BORING", "Numeric", "No", ""),
    ("BORING_ID_ARG_VBM_001", "ENTER THE ID BORING", "Numeric", "No", ""),
    ("CG_HO STOCK_SRG 6 TO 60 BOTH DC", "HO STOCK MORE THAN 0.04mm", "Single select", "No", "YES, NO"),
    ("CG_HOANING_ARG_002", "ENSURE HOANING STOCK WITHIN 0.04MM", "Single select", "No", "YES, NO"),
    ("CG_ID_ARG_003", "ENETR THE ID GRINDING VALUE", "Numeric", "No", ""),
    ("CG_ID_ARG_003_ABOVE_60", "ENETR THE ID GRINDING VALUE", "Numeric", "No", ""),
    ("CG_OD GRINDING_SPG", "ENTER THE OD GRINDING VALUE", "Numeric", "No", ""),
    ("CG_TAPER_APG_LESS THAN 6", "TAPER AND OVALITY TO BE WITHIN 0.005 MICRON", "Single select", "No", "YES, NO"),
    ("CG_TAPPER AND OVALITY_SPG", "ENSURE TAPPER AND OVALITY WITHIN 0.002MM", "Single select", "No", "YES, NO"),
    ("CG_TAPPER_ARG_001", "ENETR THE TAPPER VALUE", "Single select", "No", "YES, NO"),
    ("CG_TAPPER_SRG 6 TO 60 BOTH DC", "TAPPER AND OVALITY WITHIN 0.002mm", "Single select", "No", "YES, NO"),
    ("CG_TAPPER_SRG ABOVE 60 AND ABOVE 60 BOTH", "TAPPER AND OVALITY WITHIN 0.001mm", "Single select", "No", "YES, NO"),
    ("CG_TAPPER_SRG_20 TO 60 DIRECT FIT BOTH DC", "TAPPER AND OVALITY WITHIN 0.001mm", "Single select", "No", "YES, NO"),
    ("CH_AIR HOLE_APG PAIR_001", "CHECK FOR AIR HOLE DEPTH", "Numeric", "No", ""),
    ("CH_AIR HOLE_APG PAIR_002", "CHECK FOR AIR HOLE DEPTH 2", "Numeric", "No", ""),
    ("CH_AIR HOLE_APG PAIR_003", "CHECK FOR AIR HOLE DEPTH 3", "Numeric", "No", ""),
    ("CH_AIR HOLE_APG_PAIR_001", "ENTER THE AIR HOLE 1", "Numeric", "No", ""),
    ("CH_AIR HOLE_APG_PAIR_002", "ENTER THE AIR HOLE 2", "Numeric", "No", ""),
    ("CH_AIR HOLE_APG_PAIR_003", "ENTER THE AIR HOLE 3", "Numeric", "No", ""),
    ("CH_AIR HOLE_ARG_002", "CHECK FOR AIR HOLE DEPTH", "Numeric", "No", ""),
    ("CH_AIR HOLE_ARG_002-1", "CHECK FOR AIR HOLE DEPTH", "Numeric", "No", ""),
    ("CH_AIR HOLE_ARG_VBM_002", "CHECK FOR AIR HOLE DEPTH", "Numeric", "No", ""),
    ("CH_AIR HOLE_ARG_VBM_002-1", "CHECK FOR AIR HOLE DEPTH", "Numeric", "No", ""),
    ("CH_AIR INLET_APG_PAIR_001", "ENTER THE AIR INLET", "Numeric", "No", ""),
    ("CH_AIR INLET_APG_PAIR_002", "ENETER THE AIR INLET 2", "Numeric", "No", ""),
    ("CH_AIR INLET_APG_PAIR_003", "ENTER THE AIR INLET 3", "Numeric", "No", ""),
    ("CH_AIR INLET_ARG_001", "CHECK AIR INLET HOLE IS 3 DIA", "Single select", "No", "YES, NO"),
    ("CH_AIR INLET_ARG_VBM_001", "CHECK AIR INLET HOLE IS 3 DIA", "Single select", "No", "YES, NO"),
    ("CH_CROSS _HOLE _DIA _APG_PAIR", "ENTER THE CROSS HOLE DIA 1", "Numeric", "No", ""),
    ("CH_CROSS _HOLE _DIA _APG_PAIR_002", "ENTER THE CROSS HOLE DIA 2", "Numeric", "No", ""),
    ("CH_CROSS _HOLE _DIA _APG_PAIR_003", "ENTER THE CROSS HOLE DIA 3", "Numeric", "No", ""),
    ("CH_JET HOLE REMING SIZE_002", "ENTER THE JET HOLE REMING SIZE 2", "Numeric", "No", ""),
    ("CH_JET HOLE_ARG_003", "ENTER THE JET HOLE DIA", "Numeric", "No", ""),
    ("CH_JET HOLE_ARG_003 -1", "ENTER THE JET HOLE DIA", "Numeric", "No", ""),
    ("CH_JET HOLE_ARG_VBM_003", "ENTER THE JET HOLE DIA", "Numeric", "No", ""),
    ("CH_JET HOLE_ARG_VBM_003 -1", "ENTER THE JET HOLE DIA", "Numeric", "No", ""),
    ("CH_JET POSITION_ARG_004", "ENTER THE JET POSITION VALUE", "Numeric", "No", ""),
    ("CH_JET POSITION_ARG_004-1", "ENTER THE JET POSITION VALUE", "Numeric", "No", ""),
    ("CH_JET POSITION_ARG_VBM_004", "ENTER THE JET POSITION VALUE", "Numeric", "No", ""),
    ("CH_JET POSITION_ARG_VBM_004-1", "ENTER THE JET POSITION VALUE", "Numeric", "No", ""),
    ("CH_PCD_APG PAIR", "ENTER THE PCD VALUE", "Numeric", "No", ""),
    ("CH_PCD_APG_PAIR_001", "ENTER PCD VALUE", "Numeric", "No", ""),
    ("CH_PCD_APG_PAIR_002", "ENTER THE PCD VALUE 2", "Numeric", "No", ""),
    ("CH_PCD_APG_PAIR_003", "ENTER THE PCD VALUE 3", "Numeric", "No", ""),
    ("CH_POSITION_APG_PAIR_001", "ENTER THE POSITION 1", "Numeric", "No", ""),
    ("CH_POSITION_APG_PAIR_002", "ENTER THE POSITION 2", "Numeric", "No", ""),
    ("CH_POSITION_APG_PAIR_003", "ENTER THE POSTION 3", "Numeric", "No", ""),
    ("CH_THREAD_APG PAIR", "IS THREAD VALUE M6", "Single select", "No", "YES, NO"),
    ("CH_THREAD_ARG_005", "ENSURE THREAD SIZE IS M14X1.0P", "Single select", "No", "YES, NO"),
    ("CH_THREAD_ARG_VBM_005", "ENSURE THREAD SIZE IS M14X1.0P", "Single select", "No", "YES, NO"),
    ("CROSS HOLE M1TR 1 air escape pocket depth APG 15 AND ABOVE", "air escape pocket depth 1.2+0.2mm", "Numeric", "No", ""),
    ("CROSS HOLE M1TR 1 and 2 check if the holes are through APG 15 AND ABOVE", "check if the holes are through", "Single select", "No", "OK, NOT OK"),
    ("CROSS HOLE M1TR 1 jet hole depth APG 15 AND ABOVE", "jet hole depth 5.5 - 0.2mm", "Numeric", "No", ""),
    ("CROSS HOLE M1TR 1 JET HOLE DIA APG 15 AND ABOVE", "JET HOLE DIA 3.5 + 0.012mm", "Numeric", "No", ""),
    ("CROSS HOLE M1TR 2 air escape pocket depth APG 15 AND ABOVE", "air escape pocket 1.2+0.2mm", "Numeric", "No", ""),
    ("CROSS HOLE M1TR 2 JET HOLE DIA APG 15 AND ABOVE", "JET HOLE DIA 3.5 + 0.012mm", "Numeric", "No", ""),
    ("CROSS HOLE M1TR 2jet hole depth APG 15 AND ABOVE", "jet hole depth 5.5 - 0.2mm", "Numeric", "No", ""),
    ("HO_ID_ARG_001", "ENETR THE ID HOANING VALUE", "Numeric", "No", ""),
    ("HO_TAPPER_SRG 6 TO 60 BOTH DC", "TAPPER AND OVALITY WITHIN 0.001mm", "Single select", "No", "YES, NO"),
    ("HT HARDNESS ALL APG", "HARDNESS 60 +/- 2 HRC", "Numeric", "No", ""),
    ("HT_HARDNESS_ARG_001", "HARDNESS 60 +/- 2 HRC", "Numeric", "No", ""),
    ("HT_HARDNESS_ARG_VBM_001", "HARDNESS 60 +/- 2 HRC", "Numeric", "No", ""),
    ("HT_SPG_ALL", "HARDNESS 60 +/- 2 HRC", "Numeric", "No", ""),
    ("JET 1 MINI PIN USED ALL APG", "MINI PIN USED", "Numeric", "No", ""),
    ("JET REC_VARIATION_APG_LESS THAN 6", "VARIATION BETWEEN 2 JET RECESSION < 0.005", "Single select", "No", "YES, NO"),
    ("JET RES OP150 variation ALL APG", "variation between two jet recession less than 0.005mm", "Single select", "No", "YES, NO"),
    ("JET RES OP150 variation ALL ARG_002", "variation between two jet recession less than 0.005mm", "Single select", "No", "YES, NO"),
    ("JET RES_JET VALUE_ARG_001", "ENTER THE JET RES VALUE", "Numeric", "No", ""),
    ("JET RES_JET VALUE_ARG_ALL", "ENTER THE JET RES VALUE", "Numeric", "No", ""),
    ("JP JET 1 AND JET 2 ENSURE MINIMUM ALL APG", "ENSURE MINIMUM INTERFERENCE OF 0.012 MM", "Single select", "No", "OK, NOT OK"),
    ("JP JET 1 AND JET 2 ENSURE MINIMUM ALL ARG", "ENSURE MINIMUM INTERFERENCE OF 0.012 MM", "Single select", "No", "YES, NO"),
    ("JP JET 1 AND JET 2 ENSURE SIMILAR JET ID ALL APG", "ENSURE SIMILAR JET ID SIZE", "Single select", "No", "OK, NOT OK"),
    ("JP JET 1 AND JET 2 ENSURE SIMILAR JET ID ALL ARG", "ENSURE SIMILAR JET ID SIZE", "Single select", "No", "YES, NO"),
    ("JP JET 1 JET ID ALL APG", "JET ID", "Numeric", "No", ""),
    ("JP JET 1 JET ID ALL ARG", "JET ID", "Numeric", "No", ""),
    ("JP JET 1 MINI PIN USED ALL APG", "MINI PIN USED", "Numeric", "No", ""),
    ("JP JET 1 MINI PIN USED ALL ARG", "MINI PIN USED", "Numeric", "No", ""),
    ("JP JET 2 JET ID ALL APG", "JET ID", "Numeric", "No", ""),
    ("JP JET 2 JET ID ALL ARG", "JET ID", "Numeric", "No", ""),
    ("JP JET 2 MINI PIN USED ALL APG", "MINI PIN USED", "Numeric", "No", ""),
    ("JP JET 2 MINI PIN USED ALL ARG", "MINI PIN USED", "Numeric", "No", ""),
    ("JUST CLEAN ENTER THE OD ALL APG ABOVE 10", "ENTER THE OD AFTER TURNING AS MEASURED", "Numeric", "No", ""),
    ("JUST CLEAN IS THE GRINDING ALL APG ABOVE 10", "IS THE GRINDING ALLOWANCE MORE THAN 0.3mm", "Single select", "No", "YES, NO"),
    ("JUST CLEAN IS THE TAPPER ALL APG ABOVE 10", "IS THE TAPPER LESS THAN 0.01 mm", "Single select", "No", "YES, NO"),
    ("M1_AIR HOLE INLET_ARG_VBM_004", "ENTER THE AIR HOLE INLET", "Text", "No", ""),
    ("M1_AIRESCAPE_ARG_001", "AIR ESCAPE SLOT DRILLING", "Single select", "No", "OK, NOT OK"),
    ("M1_AIRESCAPE_ARG_VBM_001", "AIR ESCAPE SLOT DRILLING", "Single select", "No", "YES, NO"),
    ("M1_MOUNTING HOLE_ARG_VBM_004", "ENTER THE MOUNTING HOLE VALUE", "Text", "No", ""),
    ("M1_PCD_ARG_002", "ENTER THE PCD VALUES", "Numeric", "No", ""),
    ("M1_PCD_ARG_VBM_002", "ENTER THE PCD VALUES", "Numeric", "No", ""),
    ("M1_PITCH_ARG_003", "ENETR THE PITCH VALUE", "Numeric", "No", ""),
    ("M1_PITCH_ARG_VBM_003", "ENETR THE PITCH VALUE", "Numeric", "No", ""),
    ("OD", "ENTER THE OD", "Numeric", "No", ""),
    ("OD CG", "enter the od cg", "Numeric", "No", ""),
    ("OD TURNING", "enter the od turning", "Numeric", "No", ""),
    ("OD_TURNING", "ENTER THE OD VALUE", "Numeric", "No", ""),
    ("OP10 TURNING THREAD DEPTH APG 20 TO 35", "THREAD DEPTH 13mm +/- 1mm", "Numeric", "No", ""),
    ("OP10 TURNING AIR HOLE APG 15 TO 20", "AIR HOLE : 37.5 + 1mm", "Numeric", "No", ""),
    ("OP10 TURNING AIR HOLE DEPTH APG ABOVE 60", "AIR HOLE DEPTH 37.5 +1 mm", "Numeric", "No", ""),
    ("OP10 TURNING AIR HOLE DEPTH APG 10 15", "AIR HOLE DEPTH 37.5+1 mm", "Numeric", "No", ""),
    ("OP10 TURNING AIR HOLE DEPTH APG 20 TO 35", "AIR HOLE DEPTH 37.5 +1 mm", "Numeric", "No", ""),
    ("OP10 TURNING AIR HOLE DEPTH APG 35 TO 60", "AIR HOLE DEPTH : 37.5 +1 mm", "Numeric", "No", ""),
    ("OP10 TURNING CHECK FOR CHAMFERING APG", "CHECK FOR CHAMFERING AND ENSURE NO SHARPE EDGES", "Single select", "No", "YES, NO"),
    ("OP10 TURNING CHECK FOR CHAMFERING APG 10 15", "CHECK FOR CHAMFERING AND ENSURE NO SHARPE EDGES", "Single select", "No", "YES, NO"),
    ("OP10 TURNING CHECK FOR CHAMFERING APG 15 TO 20", "CHECK FOR CHAMFERING AND ENSURE NO SHARPE EDGES", "Single select", "No", "YES, NO"),
    ("OP10 TURNING CHECK FOR CHAMFERING APG 20 TO 35", "CHECK FOR CHAMFERING AND ENSURE NO SHARPE EDGES", "Single select", "No", "YES, NO"),
    ("OP10 TURNING CHECK FOR CHAMFERING APG 35 TO 60", "CHECK FOR CHAMFERING AND ENSURE NO SHARPE EDGES", "Single select", "No", "YES, NO"),
    ("OP10 TURNING CHECK FOR CHAMFERING APG ABOVE 60", "CHECK FOR CHAMFERING AND ENSURE NO SHARPE EDGES", "Single select", "No", "YES, NO"),
    ("OP10 TURNING PLUG LENGTH APG 15 TO 20", "PLUG LENGTH 40MM +.1 MM", "Numeric", "No", ""),
    ("OP10 TURNING PLUG LENGTH APG 20 TO 35", "PLUG LENGTH : 40mm + .1", "Numeric", "No", ""),
    ("OP10 TURNING PLUG LENGTH APG 35 TO 60", "PLUG LENGTH : 40mm + .1", "Numeric", "No", ""),
    ("OP10 TURNING PLUG LENGTH APG 6 TO 10", "PLUG LENGTH 45MM+.1mm", "Numeric", "No", ""),
    ("OP10 TURNING PLUG LENGTH APG ABOVE 60", "PLUG LENGTH : 40mm + .1", "Numeric", "No", ""),
    ("OP10 TURNING THREAD APG 15 TO 20", "THREAD M8X1P", "Single select", "No", "YES, NO"),
    ("OP10 TURNING THREAD APG 20 35", "THREAD : M12X1P", "Single select", "No", "YES, NO"),
    ("OP10 TURNING THREAD APG 35 TO 60", "THREAD : M14X1P", "Single select", "No", "YES, NO"),
    ("OP10 TURNING THREAD APG ABOVE 60", "THREAD : M20X1P", "Single select", "No", "YES, NO"),
    ("OP10 TURNING THREAD DEPTH APG 15 TO 20", "THREAD DEPTH 13mm+/- 1mm", "Numeric", "No", ""),
    ("OP10 TURNING THREAD DEPTH APG 35 TO 60", "THREAD DEPTH 13mm +/- 1mm", "Numeric", "No", ""),
    ("OP10 TURNING THREAD DEPTH APG ABOVE 60", "THREAD DEPTH 16mm +/- 1mm", "Numeric", "No", ""),
    ("OP10_TURNING AIR HOLE DEPTH APG 6 TO 10", "AIR HOLE DEPTH 37.5 + 1mm", "Numeric", "No", ""),
    ("OP10_TURNING CHECK FOR CHARMFERING APG 6 TO 10", "CHECK FOR CHAMFERING AND ENSURE NO SHARPE EDGES", "Single select", "No", "YES, NO"),
    ("OP10_TURNING PLUG LENGTH APG 10 TO 15", "PLUG LENGTH : 40mm +0.1mm", "Numeric", "No", ""),
    ("OP10_TURNING PLUGLENGTH APG 6 TO 10", "PLUGLENGTH 45mm +/- 0.1mm", "Numeric", "No", ""),
    ("OP10_TURNING THREAD APG 10 TO 15", "THREAD M6X1P", "Single select", "No", "YES, NO"),
    ("OP10_TURNING THREAD APG 6 TO 10", "THREAD M6X1P", "Single select", "No", "YES, NO"),
    ("OP10_TURNING THREAD DEPTH APG 10 TO 15", "THREAD DEPTH 13mm+ 1mm", "Numeric", "No", ""),
    ("OP10_TURNING THREAD DEPTH APG 6 TO 10", "THREAD DEPTH 13mm +/- 1mm", "Numeric", "No", ""),
    ("OP10_TURNING_ARG_001", "ENTER THE OD VALUE", "Numeric", "No", ""),
    ("OP10_TURNING_ARG_VBM_001", "ENTER THE OD VALUE", "Numeric", "No", ""),
    ("OP10_TURNING_CHAMFERING_ARG_003", "CHECK FOR CHAMFERING AND NO SHARP EDGES", "Single select", "No", "OK, NOT OK"),
    ("OP10_TURNING_CHAMFERING_ARG_VBM_003", "CHECK FOR CHAMFERING AND NO SHARP EDGES", "Single select", "No", "YES, NO"),
    ("OP10_TURNING_THICKNESS_ARG_002", "ENETR THE THICKNESS VALUE", "Numeric", "No", ""),
    ("OP10_TURNING_THICKNESS_ARG_VBM_002", "ENETR THE THICKNESS VALUE", "Numeric", "No", ""),
    ("OUTER DIA TURNING", "ENTER THE OD", "Numeric", "No", ""),
    ("QC jet hole symmetry APG 6 TO 20", "hole symmetry 0.03", "Numeric", "No", ""),
    ("QC jet hole symmetry APG 20 to 150", "hole symmetry 0.05", "Numeric", "No", ""),
    ("QC_JET HOLE SYMMETRY_ARG_001", "HOLE SYMMETRY 0.03", "Text", "No", ""),
    ("QC_JET HOLE SYMMETRY_ARG_002 (20 TO 150)", "JET HOLE SYMMETRY 0.05", "Numeric", "No", ""),
    ("QC_JET HOLE SYMMETRY_ARG_VBM_001", "HOLE SYMMETRY 0.03", "Text", "No", ""),
    ("QC_JET HOLE SYMMETRY_ARG_VBM_002 (20 TO 150)", "JET HOLE SYMMETRY 0.05", "Text", "No", ""),
    ("SAMPLE PARAMETER", "THIS IS WHERE YOU TYPE THE DISCRIPTION _001 THIS WILL BE VISIBLE AS NAME", "Single select", "No", "YES, NO"),
    ("SD_AIR FLOW_APG_LESS THAN 6", "AIR FLOW EVEN", "Single select", "No", "YES, NO"),
    ("SD_AIR HOLE_APG_LESS THAN 6", "AIR HOLE DIA IS MEASURED AS PER DWG", "Single select", "No", "YES, NO"),
    ("SD_JET HOLE DIA_APG_PAIR_001", "ENETER THE JET HOLE DIA 1", "Numeric", "No", ""),
    ("SD_JET HOLE DIA_APG_PAIR_002", "ENTER THE JET HOLE DIA 2", "Numeric", "No", ""),
    ("SD_JET HOLE DIA_APG_PAIR_003", "EN", "Numeric", "No", ""),
    ("SD_JET HOLE_ARG_001", "ENTER THE JET HOLE DIA", "Numeric", "No", ""),
    ("SD_JET HOLE_ARG_001-2", "ENTER THE JET HOLE DIA 2", "Numeric", "No", ""),
    ("SD_JET POSSITION_APG_PAIR_001", "ENTER THE JET POSTION 1", "Numeric", "No", ""),
    ("SD_JET POSSITION_APG_PAIR_002", "ENETER THE JET POSSITION", "Numeric", "No", ""),
    ("SD_JET POSSITION_APG_PAIR_003", "ENTER THE JET POSSITION 3", "Numeric", "No", ""),
    ("SD_JET POSSITION_ARG_002", "ENETR THE JET POSSITION VALUE", "Numeric", "No", ""),
    ("SD_JET POSSITION_ARG_002-1", "ENETR THE JET POSSITION VALUE 2", "Numeric", "No", ""),
    ("SD_SYMMETRY_APG_LESS THAN 6", "SYMMETRY WITHIN 0.020 MICRON", "Single select", "No", "YES, NO"),
    ("SPG_TURNING_CHAMFERING_001", "CHECK FOR CHAMFERING AND SHARPE EDGES", "Single select", "No", "YES, NO"),
    ("SPG_TURNING_OD", "ENTER THE OD VALUE", "Numeric", "No", ""),
    ("SRG_CG", "ENTER THE VALUE", "Numeric", "No", ""),
    ("SRG_HO", "ENTER THE VALUE", "Numeric", "No", ""),
    ("SRG_ID_TURNING", "ENTER THE ID VALUE", "Numeric", "No", ""),
    ("SRG_WC", "ENETR THE VALUE", "Numeric", "No", ""),
    ("SUB ZERO ENSURE -80 DEGREE CELSIUS ALL APG", "ENSURE -80 DEGREE CELSIUS", "Single select", "No", "OK, NOT OK"),
    ("SUB ZERO ENSURE -80 DEGREE CELSIUS ALL ARG", "ENSURE -80 DEGREE CELSIUS", "Single select", "No", "YES, NO"),
    ("SUB ZERO ENSURE -80 DEGREE CELSIUS ALL ARG VBM", "ENSURE -80 DEGREE CELSIUS", "Single select", "No", "YES, NO"),
    ("SUB ZERO ENSURE -80 DEGREE CELSIUS ALL SPG", "ENSURE -80 DEGREE CELSIUS", "Single select", "No", "YES, NO"),
    ("THREAD APG_10_15", "IS THE THREAD SPEC M6x1P", "Single select", "No", "YES, NO"),
    ("WC_TAPPER_SRG LESS THAN 6", "TAPPER AND OVALITY WITHIN 0.001mm", "Single select", "No", "YES, NO"),
]

# Representative subset of process templates covering all families and operations
# (full list of 111 non-blank templates from File B, DESIGN_* and RM_* filtered out at load time).
TEMPLATES = [
    ("2 PAIR APG SD", "2 PAIR APG SD", "PAIR APG", ["OP10_TURNING", "OP20_JC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "SUPER_DRILL", "SPRK_APG", "M1TR_APG_PAIR"]),
    ("3 PAIR APG SD", "3 PAIR APG SD", "PAIR APG", ["OP10_TURNING", "OP20_JC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "SUPER_DRILL", "SPRK_APG", "M1TR_APG_PAIR"]),
    ("ACG", "AIR CALIPER", "ACG", ["PRE_TOOLING", "HT_ACG", "BAZZING_ACG", "SG_ACG", "SD_ACG", "JR/AE_ACG", "ASSEMBLE_ACG", "SZ_ACG"]),
    ("APG 10 TO 15 OUTSOURCE", "APG 10 TO 15 OUTSOURCE", "APG", ["OP10_TURNING", "OP20_JC", "OP40_50_CH", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "SUPER_DRILL"]),
    ("APG 15 TO 20 SD", "APG 15 TO 20 SD", "APG", ["OP10_TURNING", "OP20_JC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "SUPER_DRILL"]),
    ("APG 20 TO 35 SD", "APG 20 TO 35 SD", "APG", ["OP10_TURNING", "OP20_JC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "SUPER_DRILL"]),
    ("APG 35 TO 60 SD", "APG 35 TO 60 SD", "APG", ["OP10_TURNING", "OP20_JC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "SUPER_DRILL"]),
    ("APG 6 TO 10 OUTSOURCE", "APG 6 TO 10 OUTSOURCE", "APG", ["OP10_TURNING", "OP20_JC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "SUPER_DRILL"]),
    ("APG ABOVE 60 SD", "APG ABOVE 60 SD", "APG", ["OP10_TURNING", "OP20_JC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "SUPER_DRILL"]),
    ("APG DIA 6 TO 10 INHOUSE", "APG DIA 6 TO 10 INHOUSE", "APG", ["OP10_TURNING", "OP20_JC", "OP40_50_CH", "OP60_QC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING"]),
    ("APG LESS THAN 6", "APG LESS THAN 6", "APG", ["OP140_CG", "SUPER_DRILL", "OP150_SG_JET_RECESS", "OP170_VA"]),
    ("APG_10 TO 15_OUTSOURCE_SD_CARBIDE", "APG_10 TO 15_OUTSOURCE_SD_CARBIDE", "APG_CARBIDE", ["TURNING_APG_CARBIDE", "HT_APG_CARBIDE", "SZ_APG_CARBIDE", "CG_01_APG_CARBIDE", "BRAZZING_APG_CARBIDE", "CG_02_APG_CARDIDE", "SD_APG_CARBIDE", "QC_APG_CARBIDE", "JET_RECESS_APG_CARBIDE", "VA_APG_CARBIDE", "MARKING_APG_CARBIDE"]),
    ("APG_10_15 INHOUSE", "APG_10_15 INHOUSE", "APG", ["OP10_TURNING", "OP20_JC", "OP40_50_CH", "OP60_QC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP130_JP", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING"]),
    ("APG_15 TO 20_SD_CARBIDE", "APG_15 TO 20_SD_CARBIDE", "APG_CARBIDE", ["TURNING_APG_CARBIDE", "HT_APG_CARBIDE", "SZ_APG_CARBIDE", "CG_01_APG_CARBIDE", "BRAZZING_APG_CARBIDE", "CG_02_APG_CARDIDE", "SD_APG_CARBIDE", "QC_APG_CARBIDE", "JET_RECESS_APG_CARBIDE", "VA_APG_CARBIDE", "MARKING_APG_CARBIDE"]),
    ("APG_15_20 JP", "APG_15_20 JP", "APG", ["OP10_TURNING", "OP20_JC", "OP40_50_CH", "OP60_QC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP130_JP", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING"]),
    ("APG_20 TO 35_SD_CARBIDE", "APG_20 TO 35_SD_CARBIDE", "APG_CARBIDE", ["TURNING_APG_CARBIDE", "HT_APG_CARBIDE", "SZ_APG_CARBIDE", "CG_01_APG_CARBIDE", "BRAZZING_APG_CARBIDE", "CG_02_APG_CARDIDE", "SD_APG_CARBIDE", "QC_APG_CARBIDE", "JET_RECESS_APG_CARBIDE", "VA_APG_CARBIDE", "MARKING_APG_CARBIDE"]),
    ("APG_20-35 JP", "APG_20-35 JP", "APG", ["OP10_TURNING", "OP20_JC", "OP40_50_CH", "OP60_QC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP130_JP", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING"]),
    ("APG_35 TO 60_SD_CARBIDE", "APG_35 TO 60_SD_CARBIDE", "APG_CARBIDE", ["TURNING_APG_CARBIDE", "HT_APG_CARBIDE", "SZ_APG_CARBIDE", "CG_01_APG_CARBIDE", "BRAZZING_APG_CARBIDE", "CG_02_APG_CARDIDE", "SD_APG_CARBIDE", "QC_APG_CARBIDE", "JET_RECESS_APG_CARBIDE", "VA_APG_CARBIDE", "MARKING_APG_CARBIDE"]),
    ("APG_35-60 JP", "APG_35-60 JP", "APG", ["OP10_TURNING", "OP20_JC", "OP40_50_CH", "OP60_QC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP130_JP", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING"]),
    ("APG_6 TO 10_OUTSOURCE_SD_CARBIDE", "APG_6 TO 10_OUTSOURCE_SD_CARBIDE", "APG_CARBIDE", ["TURNING_APG_CARBIDE", "HT_APG_CARBIDE", "SZ_APG_CARBIDE", "CG_01_APG_CARBIDE", "BRAZZING_APG_CARBIDE", "CG_02_APG_CARDIDE", "SD_APG_CARBIDE", "QC_APG_CARBIDE", "JET_RECESS_APG_CARBIDE", "VA_APG_CARBIDE", "MARKING_APG_CARBIDE"]),
    ("APG_ABOVE 60 JP", "APG_ABOVE 60 JP", "APG", ["OP10_TURNING", "OP20_JC", "OP40_50_CH", "OP60_QC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP130_JP", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING"]),
    ("APG_ABOVE_60_SD_CARBIDE", "APG_ABOVE_60_SD_CARBIDE", "APG_CARBIDE", ["TURNING_APG_CARBIDE", "HT_APG_CARBIDE", "SZ_APG_CARBIDE", "CG_01_APG_CARBIDE", "BRAZZING_APG_CARBIDE", "CG_02_APG_CARDIDE", "SD_APG_CARBIDE", "QC_APG_CARBIDE", "JET_RECESS_APG_CARBIDE", "VA_APG_CARBIDE", "MARKING_APG_CARBIDE"]),
    ("APG_VBM_JP", "APG_VBM_JP", "APG", ["OP10_TURNING", "OP20_JC", "OP40_50_CH", "OP60_QC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP130_JP", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "APG_SPRK"]),
    ("APG_VBM_SD", "APG_VBM_SD", "APG", ["OP10_TURNING", "OP20_JC", "OP60_QC", "OP80_HT", "OP90_SZ", "OP100_BLK", "OP140_CG", "OP150_SG_JET_RECESS", "OP170_VA", "OP200_MARKING", "APG_VBM_SD", "APG_SPRK"]),
    ("APG_VBM_SD_CARBIDE", "APG_VBM_SD_CARBIDE", "APG_CARBIDE", ["TURNING_APG_CARBIDE", "HT_APG_CARBIDE", "SZ_APG_CARBIDE", "CG_01_APG_CARBIDE", "BRAZZING_APG_CARBIDE", "CG_02_APG_CARDIDE", "SD_APG_CARBIDE", "QC_APG_CARBIDE", "JET_RECESS_APG_CARBIDE", "VA_APG_CARBIDE", "MARKING_APG_CARBIDE", "SPRK_APG"]),
    ("ARG_15_To_25_VBM", "ARG_15_To_25_VBM", "ARG", ["OP10_TURNING_ARG", "M1_ARG", "BORING_ARG", "CH_ARG", "QC_ARG", "HT_ARG", "SZ_ARG", "JP_ARG", "SG_TOP_ARG", "CG_ARG", "HO_ARG", "JET_RECESS_ARG", "VA_ARG", "JC_ARG", "TOP_BOTTOM_SG", "MARKING_ARG"]),
    ("ARG_25_To_40_VBM", "ARG_25_To_40_VBM", "ARG", ["OP10_TURNING_ARG", "M1_ARG", "BORING_ARG", "CH_ARG", "QC_ARG", "HT_ARG", "SZ_ARG", "JP_ARG", "SG_TOP_ARG", "CG_ARG", "HO_ARG", "JET_RECESS_ARG", "VA_ARG", "JC_ARG", "TOP_BOTTOM_SG", "MARKING_ARG"]),
    ("ARG_40_To_65_VBM", "ARG_40_To_65_VBM", "ARG", ["OP10_TURNING_ARG", "M1_ARG", "BORING_ARG", "CH_ARG", "QC_ARG", "HT_ARG", "SZ_ARG", "JP_ARG", "SG_TOP_ARG", "CG_ARG", "HO_ARG", "JET_RECESS_ARG", "VA_ARG", "JC_ARG", "TOP_BOTTOM_SG", "MARKING_ARG"]),
    ("ARG_6_To_15_VBM", "ARG_6_To_15_VBM", "ARG", ["OP10_TURNING_ARG", "M1_ARG", "BORING_ARG", "CH_ARG", "QC_ARG", "HT_ARG", "SZ_ARG", "JP_ARG", "SG_TOP_ARG", "CG_ARG", "HO_ARG", "JET_RECESS_ARG", "VA_ARG", "JC_ARG", "TOP_BOTTOM_SG", "MARKING_ARG"]),
    ("ARG_ALUMINIM_HOSUING_TYPE", "ARG_ALUMINIM_HOSUING_TYPE", "ACCESSORIES", ["TURNING_ALUMINIM", "M1TR_ALUMINIM"]),
    ("ARG_CARBIDE", "ARG_CARBIDE", "ARG CARBIDE", ["TURNING_ARG_CARBIDE", "M1TR_ARG_CARBIDE", "HT_ARG_CARBIDE", "SUBZERO_ARG_CARBIDE", "SG_ARG_CARBIDE", "CG_ARG_CARBIDE", "SHRINK FIT_ARG_CARBIDE", "SG_ARG_CARBIDE_2", "CG_ID_OD_ARG_CARBIDE", "SD_ARG_CARBIDE", "HO_ARG_CARBIDE", "A/E_SLOT_ARG_CARBIDE", "CG_JET RECESS_ARG_CARBIDE"]),
    ("SPG_DIA_6 TO 10", "SPG_DIA_6 TO 10", "SPG", ["TURNING_SPG", "HT_SPG", "SZ_SPG", "TAPER_SHANK_GRINDING_SPG", "BLK_SPG", "CG_SPG", "CA_SPG", "VA_SPG", "MARKING_SPG"]),
    ("SPG_DIA_10 TO 14", "SPG_DIA_10 TO 14", "SPG", ["TURNING_SPG", "HT_SPG", "SZ_SPG", "TAPER_SHANK_GRINDING_SPG", "BLK_SPG", "CG_SPG", "CA_SPG", "VA_SPG", "MARKING_SPG"]),
    ("SPG_DIA_14 TO 18", "SPG_DIA_14 TO 18", "SPG", ["TURNING_SPG", "HT_SPG", "SZ_SPG", "TAPER_SHANK_GRINDING_SPG", "BLK_SPG", "CG_SPG", "CA_SPG", "VA_SPG", "MARKING_SPG"]),
    ("SPG_DIA_18 TO 24", "SPG_DIA_18 TO 24", "SPG", ["TURNING_SPG", "HT_SPG", "SZ_SPG", "TAPER_SHANK_GRINDING_SPG", "BLK_SPG", "CG_SPG", "CA_SPG", "VA_SPG", "MARKING_SPG"]),
    ("SPG_DIA_24 TO 30", "SPG_DIA_24 TO 30", "SPG", ["TURNING_SPG", "HT_SPG", "SZ_SPG", "TAPER_SHANK_GRINDING_SPG", "BLK_SPG", "CG_SPG", "CA_SPG", "VA_SPG", "MARKING_SPG"]),
    ("SPG_DIA_3 TO 6", "SPG_DIA_3 TO 6", "SPG", ["TURNING_SPG", "HT_SPG", "SZ_SPG", "TAPER_SHANK_GRINDING_SPG", "BLK_SPG", "CG_SPG", "CA_SPG", "VA_SPG", "MARKING_SPG"]),
    ("SPG_DIA_30 TO 40", "SPG_DIA_30 TO 40", "SPG", ["TURNING_SPG", "HT_SPG", "SZ_SPG", "TAPER_SHANK_GRINDING_SPG", "BLK_SPG", "CG_SPG", "CA_SPG", "VA_SPG", "MARKING_SPG"]),
    ("SPG_DIA_40 TO 65", "SPG_DIA_40 TO 65", "SPG", ["TURNING_SPG", "HT_SPG", "SZ_SPG", "BLK_SPG", "CG_SPG", "CA_SPG", "VA_SPG", "MARKING_SPG"]),
    ("SRG_6_TO_60", "SRG_6_TO_60", "SRG", ["OP10_TURNING_SRG", "OP80_HT_SRG", "OP90_SZ_SRG", "OP100_BLK_SRG", "OP_SG_BS", "OP_SG_SS", "OP_CA_SRG", "OP140_CG_SRG", "OP_HO_SRG"]),
    ("SRG_6_TO_60_DULL CHROME", "SRG_6_TO_60_DULL CHROME", "SRG", ["OP10_TURNING_SRG", "OP80_HT_SRG", "OP90_SZ_SRG", "OP_SG_BS", "OP_CA_SRG", "OP140_CG_SRG", "OP_HO_SRG", "OP_DCPL"]),
    ("SRG_ABOVE_60", "SRG_ABOVE_60", "SRG", ["OP10_TURNING_SRG", "OP80_HT_SRG", "OP90_SZ_SRG", "OP100_BLK_SRG", "OP_SG_BS", "OP_SG_SS", "OP_CA_SRG", "OP140_CG_SRG"]),
    ("SRG_ABOVE_60_DULL CHROME", "SRG_ABOVE_60_DULL CHROME", "SRG", ["OP10_TURNING_SRG", "OP80_HT_SRG", "OP90_SZ_SRG", "OP_SG_BS", "OP_CA_SRG", "OP140_CG_SRG", "OP_DCPL"]),
    ("SRG_LESS THAN_6", "SRG_LESS THAN_6", "SRG", ["OP10_TURNING_SRG", "OP80_HT_SRG", "OP90_SZ_SRG", "OP100_BLK_SRG", "OP_SG_BS", "OP_SG_SS", "OP_WC", "OP_CA_SRG"]),
    ("SRG_LESS THAN_6_DULL CHROME", "SRG_LESS THAN_6_DULL CHROME", "SRG", ["OP10_TURNING_SRG", "OP80_HT_SRG", "OP90_SZ_SRG", "OP_SG_BS", "OP_WC", "OP_CA_SRG", "OP_DCPL"]),
    ("SD", "SETTING_DISK", "SETTING DISK", ["TURNING_SD", "HT_SD", "SZ_SD", "SG_SD", "BLACKENING_SD", "CG_SD"]),
    ("BASE_PLATE", "BASE_PLATE", "ACCESSORIES", ["TURNING_BS", "MILLING_BS", "BLK_BS"]),
    ("BUTTING STOPPER", "BUTTING STOPPER", "ACCESSORIES", ["OP10_TURNING_BUTTING STOPPER", "HARDENING_BUTTING STOPPER", "SUB ZERO_BUTTING STOPPER", "OP100_BLK_BUTTING STOPPER", "SG_BUTTING STOPPER", "CG_BUTTING STOPPER"]),
    ("CARBIDE_BUSH", "CARBIDE_BUSH", "ACCESSORIES", ["WC_CARBIDE"]),
    ("DEPTH COLLAR", "DEPTH COLLAR", "ACCESSORIES", ["OP10_TURNING DEPTH COLLAR", "OP100_BLK DEPTH COLLAR", "TAPPING_DEPTH COLLAR"]),
    ("EXTENION", "EXTENION", "ACCESSORIES", ["OP10_TURNING_EXTENTION", "OP100_BLK EXTENTION"]),
    ("FEET PLATE", "FEET PLATE", "ACCESSORIES", ["OP10_TURNING_FP", "MILLING_FP", "SG_FP", "OP100_BLK_FP"]),
    ("HORIZONTAL BENCH MOUNT PLATE", "HORIZONTAL BENCH MOUNT PLATE", "ACCESSORIES", ["OP10_TURNING_HRMP", "MILLING_HBMP", "SG_HBMP", "OP100_BLK_HBMP"]),
    ("JIG - FEET", "JIG - FEET", "ACCESSORIES", ["OP10_TURNING_JIG FEET", "M1_JIG FEET", "OP100_BLK_JIG FEET"]),
    ("VERTICAL BENCH MOUNT PLATE", "VERTICAL BENCH MOUNT PLATE", "ACCESSORIES", ["OP10_TURNING_VBMP", "MILLING_VBMP", "SG_VBMP", "OP100_BLK_VBMP"]),
]


def clean(s: str) -> str:
    return re.sub(r"\s+", " ", s or "").strip()


def make_code(name: str, max_len: int = 64, used: set[str] | None = None) -> str:
    c = clean(name)
    if len(c) > max_len:
        c = c[:max_len].rstrip()
    if used is not None:
        base = c
        i = 2
        while c.lower() in used:
            suffix = f"_{i}"
            c = base[: max_len - len(suffix)].rstrip() + suffix
            i += 1
        used.add(c.lower())
    return c


def map_data_type(raw: str) -> str:
    r = clean(raw).lower()
    if r == "numeric":
        return "NUMERIC"
    if r == "single select":
        return "SINGLE_SELECT"
    if r == "text":
        return "TEXT"
    raise ValueError(f"Unsupported parameter type: {raw}")


def pick_params_for_op(op_code: str, param_codes: list[str], max_params: int = 5) -> list[str]:
    """Heuristically pick 2 to 5 relevant parameters for an operation code."""
    u = op_code.upper()
    keyword_groups = [
        (["TURNING"], ["TURNING", "OD", "PLUG LENGTH"]),
        (["BORING"], ["BORING"]),
        (["_JC", "JC_"], ["JUST CLEAN", "OD"]),
        (["_CH", "CH_"], ["CH_", "CROSS HOLE"]),
        (["_HT", "HT_", "HARDENING"], ["HT_", "HT "]),
        (["_SZ", "SZ_", "SUB ZERO", "SUBZERO"], ["SUB ZERO"]),
        (["_BLK", "BLK_", "BLACKENING"], ["BLK"]),
        (["_CG", "CG_"], ["CG_", "OD CG"]),
        (["_HO", "HO_"], ["HO_", "HOANING"]),
        (["JET_RECESS", "JET REC", "JR/AE"], ["JET REC", "JET RES"]),
        (["_JP", "JP_"], ["JP JET"]),
        (["_SD", "SD_", "SUPER_DRILL"], ["SD_", "APG_SD"]),
        (["M1", "MILLING"], ["M1_"]),
        (["_QC", "QC_"], ["QC_", "QC "]),
        (["_WC", "WC_"], ["WC_", "SRG_WC"]),
    ]
    matched: list[str] = []
    for op_kws, p_kws in keyword_groups:
        if any(k in u for k in op_kws):
            for p in param_codes:
                pu = p.upper()
                if any(pk in pu for pk in p_kws) and p not in matched:
                    matched.append(p)
                if len(matched) >= max_params:
                    return matched
    # Ensure at least 2 parameters for testing full flow
    if len(matched) < 2:
        for fallback in ["OD", "OD TURNING", "APG_OD_TURNING", "SAMPLE PARAMETER"]:
            for p in param_codes:
                if p.upper() == fallback and p not in matched:
                    matched.append(p)
                    break
            if len(matched) >= 2:
                break
    return matched[:max_params]


class ApiClient:
    def __init__(self, base_url: str, token: str):
        self.base_url = base_url.rstrip("/")
        self.token = token

    def request(self, method: str, path: str, body=None):
        url = f"{self.base_url}{path}"
        data = json.dumps(body).encode("utf-8") if body is not None else None
        headers = {
            "Authorization": f"Bearer {self.token}",
            "Content-Type": "application/json",
            "Accept": "application/json",
        }
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                raw = resp.read().decode("utf-8")
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as e:
            detail = e.read().decode("utf-8", errors="replace")
            raise RuntimeError(f"{method} {path} -> HTTP {e.code}: {detail}") from e

    def list_all(self, path: str, size: int = 100) -> list[dict]:
        items: list[dict] = []
        page = 0
        while True:
            sep = "&" if "?" in path else "?"
            res = self.request("GET", f"{path}{sep}page={page}&size={size}")
            if isinstance(res, list):
                return res
            content = res.get("items") or res.get("content") or []
            items.extend(content)
            total = res.get("totalElements", res.get("total", len(items)))
            if not content or len(items) >= total:
                break
            page += 1
        return items


def login(base_url: str, login_id: str, password: str) -> str:
    url = f"{base_url.rstrip('/')}/api/v1/auth/login"
    body = json.dumps({"login": login_id, "password": password}).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        headers={"Content-Type": "application/json", "Accept": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = json.loads(resp.read().decode("utf-8"))
        return data["accessToken"]


def main() -> int:
    base_url = os.environ.get("API_BASE_URL", "http://localhost:8080")
    login_id = (
        os.environ.get("ADMIN_LOGIN")
        or os.environ.get("ADMIN_USERNAME")
        or os.environ.get("API_USERNAME")
    )
    password = os.environ.get("ADMIN_PASSWORD") or os.environ.get("API_PASSWORD")
    if not login_id or not password:
        print("ERROR: Set ADMIN_LOGIN and ADMIN_PASSWORD environment variables.", file=sys.stderr)
        return 1

    token = login(base_url, login_id, password)
    api = ApiClient(base_url, token)

    stats = {
        "parameters": {"created": 0, "skipped": 0, "failed": 0},
        "options": {"created": 0, "skipped": 0, "failed": 0},
        "operations": {"created": 0, "skipped": 0, "failed": 0},
        "links": {"created": 0, "skipped": 0, "failed": 0},
        "templates": {"created": 0, "skipped": 0, "failed": 0},
        "activated": {"created": 0, "skipped": 0, "failed": 0},
    }
    failures: list[str] = []

    # 1. Resolve default section
    sections = api.list_all("/api/v1/sections")
    active_sections = [s for s in sections if s.get("active", True)]
    if not active_sections:
        print("ERROR: No active section found via GET /api/v1/sections", file=sys.stderr)
        return 1
    default_section_id = active_sections[0]["id"]
    print(f"Using default section: {active_sections[0].get('code')} ({default_section_id})")

    # 2. Load parameters
    existing_params = {p["code"].lower(): p for p in api.list_all("/api/v1/parameters")}
    used_param_codes: set[str] = set()
    param_id_by_code: dict[str, str] = {}
    ordered_param_codes: list[str] = []

    for raw_name, raw_text, raw_type, raw_opt, raw_vals in PARAMETERS:
        name = clean(raw_name)[:150]
        code = make_code(raw_name, 64, used_param_codes)
        data_type = map_data_type(raw_type)
        is_optional = clean(raw_opt).lower() == "yes"
        ordered_param_codes.append(code)

        if code.lower() in existing_params:
            param = existing_params[code.lower()]
            param_id_by_code[code] = param["id"]
            stats["parameters"]["skipped"] += 1
        else:
            payload = {
                "code": code,
                "name": name,
                "kind": "STATIC",
                "dataType": data_type,
                "isOptional": is_optional,
            }
            if data_type == "NUMERIC":
                payload["expectedNumeric"] = 0
            try:
                param = api.request("POST", "/api/v1/parameters", payload)
                existing_params[code.lower()] = param
                param_id_by_code[code] = param["id"]
                stats["parameters"]["created"] += 1
            except Exception as e:
                stats["parameters"]["failed"] += 1
                failures.append(f"parameter {code}: {e}")
                continue

        # Options for SINGLE_SELECT
        if data_type == "SINGLE_SELECT" and clean(raw_vals):
            pid = param_id_by_code[code]
            try:
                existing_opts = api.request("GET", f"/api/v1/parameters/{pid}/options") or []
                existing_opt_codes = {o["code"].lower() for o in existing_opts}
            except Exception as e:
                existing_opt_codes = set()
                failures.append(f"list options {code}: {e}")
            for opt in [clean(v) for v in raw_vals.split(",") if clean(v)]:
                opt_code = make_code(opt.upper().replace(" ", "_"), 64)
                if opt_code.lower() in existing_opt_codes:
                    stats["options"]["skipped"] += 1
                else:
                    try:
                        api.request("POST", f"/api/v1/parameters/{pid}/options", {"code": opt_code, "label": opt[:150]})
                        existing_opt_codes.add(opt_code.lower())
                        stats["options"]["created"] += 1
                    except Exception as e:
                        stats["options"]["failed"] += 1
                        failures.append(f"option {code}.{opt_code}: {e}")

    # 3. Collect unique operations from templates (excluding DESIGN_* and RM_*)
    unique_ops: list[str] = []
    seen_ops: set[str] = set()
    for _, _, _, ops in TEMPLATES:
        for op in ops:
            op_clean = clean(op)
            u = op_clean.upper()
            if u.startswith("DESIGN_") or u.startswith("RM_"):
                continue
            if op_clean.lower() not in seen_ops:
                seen_ops.add(op_clean.lower())
                unique_ops.append(op_clean)

    existing_ops = {o["code"].lower(): o for o in api.list_all("/api/v1/operations")}
    op_id_by_code: dict[str, str] = {}

    for op_code in unique_ops:
        code = make_code(op_code, 64)
        if code.lower() in existing_ops:
            op_id_by_code[op_code] = existing_ops[code.lower()]["id"]
            stats["operations"]["skipped"] += 1
        else:
            kind = "QC" if "QC" in code.upper() else "IN_HOUSE"
            payload = {
                "code": code,
                "name": clean(op_code)[:150],
                "sectionId": default_section_id,
                "kind": kind,
            }
            try:
                created = api.request("POST", "/api/v1/operations", payload)
                existing_ops[code.lower()] = created
                op_id_by_code[op_code] = created["id"]
                stats["operations"]["created"] += 1
            except Exception as e:
                stats["operations"]["failed"] += 1
                failures.append(f"operation {code}: {e}")
                continue

        # 4. Link 2-5 parameters directly to each operation
        oid = op_id_by_code[op_code]
        try:
            current_links = api.request("GET", f"/api/v1/operations/{oid}/parameters") or []
            linked_ids = {l.get("parameterId") for l in current_links}
        except Exception:
            linked_ids = set()

        selected_params = pick_params_for_op(op_code, ordered_param_codes, max_params=5)
        for pcode in selected_params:
            pid = param_id_by_code.get(pcode)
            if not pid:
                continue
            if pid in linked_ids:
                stats["links"]["skipped"] += 1
                continue
            try:
                api.request("POST", f"/api/v1/operations/{oid}/parameters", {"parameterId": pid})
                linked_ids.add(pid)
                stats["links"]["created"] += 1
            except Exception as e:
                stats["links"]["failed"] += 1
                failures.append(f"link {op_code}->{pcode}: {e}")

    # 5. Create & activate process templates
    existing_tpls = {t["code"].lower(): t for t in api.list_all("/api/v1/process-templates")}
    for t_code, t_name, t_family, ops in TEMPLATES:
        code = make_code(t_code, 64)
        filtered_ops = [op_id_by_code[o] for o in ops if o in op_id_by_code]
        if not filtered_ops:
            stats["templates"]["skipped"] += 1
            continue

        if code.lower() in existing_tpls:
            tpl = existing_tpls[code.lower()]
            stats["templates"]["skipped"] += 1
        else:
            payload = {
                "code": code,
                "name": clean(t_name)[:150],
                "description": f"Family: {clean(t_family)}" if clean(t_family) else None,
                "operationIds": filtered_ops,
            }
            try:
                tpl = api.request("POST", "/api/v1/process-templates", payload)
                existing_tpls[code.lower()] = tpl
                stats["templates"]["created"] += 1
            except Exception as e:
                stats["templates"]["failed"] += 1
                failures.append(f"template {code}: {e}")
                continue

        # Activate if DRAFT
        status = tpl.get("status", "")
        if status == "ACTIVE":
            stats["activated"]["skipped"] += 1
        else:
            try:
                detail = api.request("GET", f"/api/v1/process-templates/{tpl['id']}")
                if detail.get("status") == "ACTIVE":
                    stats["activated"]["skipped"] += 1
                else:
                    api.request(
                        "POST",
                        f"/api/v1/process-templates/{tpl['id']}/activate",
                        {"version": detail["version"]},
                    )
                    stats["activated"]["created"] += 1
            except Exception as e:
                stats["activated"]["failed"] += 1
                failures.append(f"activate {code}: {e}")

    print("\n=== SUMMARY ===")
    for k, v in stats.items():
        print(f"  {k:12s}: created={v['created']} skipped={v['skipped']} failed={v['failed']}")
    if failures:
        print(f"\n=== FAILURES ({len(failures)}) ===")
        for f in failures[:30]:
            print(f"  - {f}")
        if len(failures) > 30:
            print(f"  ... and {len(failures) - 30} more")
    return 0 if not failures else 2


if __name__ == "__main__":
    raise SystemExit(main())
