#!/usr/bin/env python3
"""Generates the bundled OpenTrack workout catalog.

MET values are rounded from the 2011 Compendium of Physical Activities. Health Connect
types are limited to stable 1.1.0 constants; niche sports fall back to OTHER_WORKOUT.
"""
import json, re, pathlib

# name, category, MET, Health Connect type, usesGps, countsSteps, tier
W = []
def add(name, cat, met, hc, gps, steps, tier):
    W.append(dict(name=name, category=cat, met=met, hc=hc, gps=gps, steps=steps, tier=tier))

# Walking
for row in [
 ("Walking","Walking",3.5,"WALKING",True,True,"HIGH"),
 ("Brisk Walking","Walking",4.3,"WALKING",True,True,"HIGH"),
 ("Power Walking","Walking",5.0,"WALKING",True,True,"HIGH"),
 ("Nordic Walking","Walking",5.9,"WALKING",True,True,"HIGH"),
 ("Treadmill Walking","Walking",3.8,"WALKING",False,True,"MEDIUM"),
 ("Incline Walking","Walking",6.0,"WALKING",False,True,"MEDIUM"),
 ("Stroller Walking","Walking",3.2,"WALKING",True,True,"HIGH"),
 ("Commuting Walk","Walking",3.5,"WALKING",True,True,"HIGH"),
 ("Dog Walking","Walking",3.0,"WALKING",True,True,"HIGH"),
 ("Race Walking","Walking",6.5,"WALKING",True,True,"HIGH"),
 ("Backpacking","Hiking & Outdoors",7.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Rucking","Hiking & Outdoors",7.5,"OTHER_WORKOUT",True,True,"HIGH"),
]: add(*row)

# Running
for row in [
 ("Running","Running",9.8,"RUNNING",True,True,"HIGH"),
 ("Jogging","Running",7.0,"RUNNING",True,True,"HIGH"),
 ("Trail Running","Running",9.8,"RUNNING",True,True,"HIGH"),
 ("Treadmill Running","Running",9.8,"RUNNING_TREADMILL",False,True,"MEDIUM"),
 ("Sprinting","Running",14.0,"RUNNING",True,True,"HIGH"),
 ("Marathon Running","Running",9.8,"RUNNING",True,True,"HIGH"),
 ("Half Marathon","Running",9.8,"RUNNING",True,True,"HIGH"),
 ("5K Run","Running",9.8,"RUNNING",True,True,"HIGH"),
 ("10K Run","Running",9.8,"RUNNING",True,True,"HIGH"),
 ("Interval Running","Running",11.0,"RUNNING",True,True,"HIGH"),
 ("Hill Repeats","Running",11.5,"RUNNING",True,True,"HIGH"),
 ("Stroller Running","Running",10.0,"RUNNING",True,True,"HIGH"),
]: add(*row)

# Cycling
for row in [
 ("Cycling","Cycling",7.5,"BIKING",True,False,"HIGH"),
 ("Road Cycling","Cycling",8.0,"BIKING",True,False,"HIGH"),
 ("Mountain Biking","Cycling",8.5,"BIKING",True,False,"HIGH"),
 ("Gravel Cycling","Cycling",8.0,"BIKING",True,False,"HIGH"),
 ("Commute Cycling","Cycling",6.8,"BIKING",True,False,"HIGH"),
 ("E-Bike Riding","Cycling",4.0,"BIKING",True,False,"MEDIUM"),
 ("Stationary Bike","Cycling",6.8,"BIKING_STATIONARY",False,False,"MEDIUM"),
 ("Spin Class","Cycling",8.5,"BIKING_STATIONARY",False,False,"MEDIUM"),
 ("BMX Riding","Cycling",8.0,"BIKING",True,False,"HIGH"),
 ("Cyclocross","Cycling",10.0,"BIKING",True,False,"HIGH"),
 ("Recumbent Bike","Cycling",6.0,"BIKING_STATIONARY",False,False,"MEDIUM"),
 ("Handcycling","Accessibility",6.0,"OTHER_WORKOUT",True,False,"HIGH"),
]: add(*row)

# Gym/strength
for row in [
 ("Weight Training","Gym & Strength",3.5,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Strength Training","Gym & Strength",3.5,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Powerlifting","Gym & Strength",6.0,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Bodybuilding","Gym & Strength",5.0,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Olympic Weightlifting","Gym & Strength",6.0,"WEIGHTLIFTING",False,False,"LOW"),
 ("Bench Press Session","Gym & Strength",3.5,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Squat Session","Gym & Strength",5.0,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Deadlift Session","Gym & Strength",6.0,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Kettlebell Training","Gym & Strength",8.0,"STRENGTH_TRAINING",False,True,"MEDIUM"),
 ("CrossFit","Gym & Strength",8.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Circuit Training","Gym & Strength",8.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Calisthenics","Gym & Strength",5.0,"CALISTHENICS",False,True,"MEDIUM"),
 ("Pull-Up Session","Gym & Strength",8.0,"CALISTHENICS",False,False,"LOW"),
 ("Push-Up Session","Gym & Strength",8.0,"CALISTHENICS",False,False,"LOW"),
 ("Resistance Bands","Gym & Strength",3.5,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Dumbbell Workout","Gym & Strength",4.0,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Barbell Workout","Gym & Strength",5.0,"STRENGTH_TRAINING",False,False,"LOW"),
 ("Functional Training","Gym & Strength",6.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Boot Camp","Fitness Classes",8.0,"BOOT_CAMP",True,True,"HIGH"),
 ("TRX Suspension Training","Gym & Strength",5.0,"OTHER_WORKOUT",False,False,"LOW"),
]: add(*row)

# HIIT
for row in [
 ("HIIT","HIIT",8.0,"HIGH_INTENSITY_INTERVAL_TRAINING",False,True,"MEDIUM"),
 ("Tabata","HIIT",10.0,"HIGH_INTENSITY_INTERVAL_TRAINING",False,True,"MEDIUM"),
 ("High Knees","HIIT",8.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Jump Rope","HIIT",12.3,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Burpees","HIIT",8.0,"CALISTHENICS",False,True,"MEDIUM"),
 ("Jumping Jacks","HIIT",8.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Box Jumps","HIIT",8.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Battle Ropes","HIIT",6.0,"OTHER_WORKOUT",False,False,"MEDIUM"),
]: add(*row)

# Yoga / mobility
for row in [
 ("Yoga","Yoga & Mobility",2.5,"YOGA",False,False,"LOW"),
 ("Vinyasa Yoga","Yoga & Mobility",3.0,"YOGA",False,False,"LOW"),
 ("Hatha Yoga","Yoga & Mobility",2.5,"YOGA",False,False,"LOW"),
 ("Power Yoga","Yoga & Mobility",4.0,"YOGA",False,False,"LOW"),
 ("Hot Yoga","Yoga & Mobility",3.5,"YOGA",False,False,"LOW"),
 ("Yin Yoga","Yoga & Mobility",2.0,"YOGA",False,False,"LOW"),
 ("Stretching","Yoga & Mobility",2.3,"STRETCHING",False,False,"LOW"),
 ("Mobility Flow","Yoga & Mobility",2.5,"STRETCHING",False,False,"LOW"),
 ("Tai Chi","Mind & Body",3.0,"OTHER_WORKOUT",False,False,"LOW"),
 ("Qigong","Mind & Body",2.5,"OTHER_WORKOUT",False,False,"LOW"),
 ("Guided Breathing","Mind & Body",1.3,"GUIDED_BREATHING",False,False,"LOW"),
 ("Meditation","Mind & Body",1.0,"OTHER_WORKOUT",False,False,"LOW"),
]: add(*row)

# Pilates
for row in [
 ("Pilates","Pilates",3.0,"PILATES",False,False,"LOW"),
 ("Mat Pilates","Pilates",3.0,"PILATES",False,False,"LOW"),
 ("Reformer Pilates","Pilates",3.5,"PILATES",False,False,"LOW"),
 ("Barre Workout","Pilates",4.0,"OTHER_WORKOUT",False,False,"LOW"),
]: add(*row)

# Team + individual sports
for row in [
 ("Soccer","Team Sports",7.0,"SOCCER",True,True,"HIGH"),
 ("American Football","Team Sports",8.0,"FOOTBALL_AMERICAN",True,True,"HIGH"),
 ("Flag Football","Team Sports",5.0,"FOOTBALL_AMERICAN",True,True,"HIGH"),
 ("Basketball","Team Sports",6.5,"BASKETBALL",True,True,"HIGH"),
 ("Cricket","Team Sports",4.8,"CRICKET",True,True,"HIGH"),
 ("Baseball","Team Sports",5.0,"BASEBALL",True,True,"HIGH"),
 ("Softball","Team Sports",5.0,"SOFTBALL",True,True,"HIGH"),
 ("Volleyball","Team Sports",4.0,"VOLLEYBALL",False,True,"MEDIUM"),
 ("Beach Volleyball","Team Sports",8.0,"VOLLEYBALL",True,True,"HIGH"),
 ("Handball","Team Sports",8.0,"HANDBALL",False,True,"MEDIUM"),
 ("Rugby","Team Sports",8.3,"RUGBY",True,True,"HIGH"),
 ("Field Hockey","Team Sports",8.0,"HOCKEY",True,True,"HIGH"),
 ("Ice Hockey","Winter Sports",8.0,"HOCKEY",False,True,"MEDIUM"),
 ("Lacrosse","Team Sports",8.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Ultimate Frisbee","Team Sports",7.0,"FRISBEE_DISC",True,True,"HIGH"),
 ("Frisbee","Team Sports",3.0,"FRISBEE_DISC",True,True,"HIGH"),
 ("Golf","Sports",3.5,"GOLF",True,True,"HIGH"),
 ("Disc Golf","Sports",3.0,"GOLF",True,True,"HIGH"),
 ("Bowling","Sports",3.0,"OTHER_WORKOUT",False,True,"LOW"),
 ("Archery","Sports",3.5,"OTHER_WORKOUT",False,False,"LOW"),
 ("Fencing","Combat Sports",6.0,"FENCING",False,False,"MEDIUM"),
 ("Horseback Riding","Equestrian",5.5,"HORSEBACK_RIDING",True,False,"MEDIUM"),
 ("Equestrian Training","Equestrian",5.5,"HORSEBACK_RIDING",True,False,"MEDIUM"),
 ("Dog Agility Training","Equestrian",5.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Marching Band","Other",4.5,"OTHER_WORKOUT",True,True,"HIGH"),
]: add(*row)

# Racquet
for row in [
 ("Table Tennis","Racquet Sports",4.0,"TABLE_TENNIS",False,True,"MEDIUM"),
 ("Badminton","Racquet Sports",5.5,"BADMINTON",False,True,"MEDIUM"),
 ("Tennis","Racquet Sports",7.3,"TENNIS",True,True,"HIGH"),
 ("Squash","Racquet Sports",7.3,"SQUASH",False,True,"MEDIUM"),
 ("Racquetball","Racquet Sports",7.0,"RACQUETBALL",False,True,"MEDIUM"),
 ("Pickleball","Racquet Sports",4.8,"TENNIS",True,True,"HIGH"),
 ("Padel","Racquet Sports",5.0,"TENNIS",True,True,"HIGH"),
 ("Sepak Takraw","Racquet Sports",8.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
]: add(*row)

# Water
for row in [
 ("Swimming","Water Sports",6.0,"SWIMMING_POOL",False,False,"LOW"),
 ("Pool Swimming","Water Sports",6.0,"SWIMMING_POOL",False,False,"LOW"),
 ("Lap Swimming","Water Sports",6.0,"SWIMMING_POOL",False,False,"LOW"),
 ("Open Water Swimming","Water Sports",6.0,"SWIMMING_OPEN_WATER",True,False,"MEDIUM"),
 ("Water Aerobics","Water Sports",5.5,"OTHER_WORKOUT",False,False,"LOW"),
 ("Aqua Jogging","Water Sports",5.8,"OTHER_WORKOUT",False,False,"LOW"),
 ("Water Polo","Water Sports",10.0,"WATER_POLO",False,False,"LOW"),
 ("Diving","Water Sports",3.0,"OTHER_WORKOUT",False,False,"LOW"),
 ("Snorkeling","Water Sports",5.0,"OTHER_WORKOUT",True,False,"MEDIUM"),
 ("Scuba Diving","Water Sports",7.0,"SCUBA_DIVING",True,False,"MEDIUM"),
 ("Surfing","Water Sports",3.0,"SURFING",True,False,"MEDIUM"),
 ("Stand-Up Paddleboarding","Water Sports",6.0,"PADDLING",True,False,"HIGH"),
 ("Kayaking","Water Sports",5.0,"PADDLING",True,False,"HIGH"),
 ("Canoeing","Water Sports",4.0,"PADDLING",True,False,"HIGH"),
 ("Rowing","Rowing & Paddling",7.0,"ROWING",True,False,"HIGH"),
 ("Dragon Boat Racing","Rowing & Paddling",6.0,"ROWING",True,False,"HIGH"),
]: add(*row)

# Hiking / outdoors / winter
for row in [
 ("Hiking","Hiking & Outdoors",6.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Trail Hiking","Hiking & Outdoors",6.5,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Backcountry Hiking","Hiking & Outdoors",7.5,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Mountain Climbing","Climbing",8.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Rock Climbing","Climbing",8.3,"ROCK_CLIMBING",False,False,"LOW"),
 ("Bouldering","Climbing",8.0,"ROCK_CLIMBING",False,False,"LOW"),
 ("Abseiling","Climbing",5.0,"ROCK_CLIMBING",False,False,"LOW"),
 ("Orienteering","Hiking & Outdoors",9.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Geocaching","Hiking & Outdoors",4.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Nature Walk","Hiking & Outdoors",3.0,"WALKING",True,True,"HIGH"),
 ("Snowshoeing","Winter Sports",8.0,"SNOWSHOEING",True,True,"HIGH"),
 ("Cross-Country Skiing","Winter Sports",9.0,"SKIING",True,False,"HIGH"),
 ("Ski Touring","Winter Sports",9.0,"SKIING",True,False,"HIGH"),
 ("Alpine Skiing","Winter Sports",7.0,"SKIING",True,False,"HIGH"),
 ("Downhill Skiing","Winter Sports",6.0,"SKIING",True,False,"HIGH"),
 ("Snowboarding","Winter Sports",5.3,"SNOWBOARDING",True,False,"HIGH"),
 ("Telemark Skiing","Winter Sports",8.0,"SKIING",True,False,"HIGH"),
 ("Sledding","Winter Sports",5.0,"OTHER_WORKOUT",True,True,"MEDIUM"),
 ("Snow Shoveling","Winter Sports",6.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Ice Fishing","Fishing & Hunting",2.0,"OTHER_WORKOUT",True,False,"LOW"),
 ("Snowman Building","Winter Sports",3.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Skijoring","Winter Sports",8.0,"SKIING",True,False,"MEDIUM"),
]: add(*row)

# Skating
for row in [
 ("Inline Skating","Skating",7.5,"SKATING",True,False,"HIGH"),
 ("Roller Skating","Skating",7.0,"SKATING",True,False,"HIGH"),
 ("Ice Skating","Winter Sports",7.0,"SKATING",False,True,"MEDIUM"),
 ("Skateboarding","Skating",5.0,"SKATING",True,True,"MEDIUM"),
 ("Longboarding","Skating",5.0,"SKATING",True,True,"MEDIUM"),
 ("Rollerblading","Skating",7.5,"SKATING",True,False,"HIGH"),
]: add(*row)

# Combat
for row in [
 ("Boxing","Combat Sports",7.8,"BOXING",False,False,"MEDIUM"),
 ("Kickboxing","Combat Sports",10.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Muay Thai","Combat Sports",10.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Karate","Combat Sports",10.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Judo","Combat Sports",10.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Taekwondo","Combat Sports",10.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Brazilian Jiu-Jitsu","Combat Sports",10.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Wrestling","Combat Sports",6.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Mixed Martial Arts","Combat Sports",10.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Aikido","Combat Sports",8.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Krav Maga","Combat Sports",10.0,"MARTIAL_ARTS",False,False,"MEDIUM"),
 ("Capoeira","Dance",8.0,"MARTIAL_ARTS",False,True,"MEDIUM"),
]: add(*row)

# Dance
for row in [
 ("Dancing","Dance",5.0,"DANCING",False,True,"MEDIUM"),
 ("Ballroom Dancing","Dance",3.5,"DANCING",False,True,"MEDIUM"),
 ("Salsa Dancing","Dance",5.0,"DANCING",False,True,"MEDIUM"),
 ("Zumba","Dance",7.0,"DANCING",False,True,"MEDIUM"),
 ("Hip Hop Dance","Dance",5.5,"DANCING",False,True,"MEDIUM"),
 ("Ballet","Dance",5.0,"DANCING",False,True,"MEDIUM"),
 ("Contemporary Dance","Dance",5.0,"DANCING",False,True,"MEDIUM"),
 ("Swing Dancing","Dance",5.0,"DANCING",False,True,"MEDIUM"),
 ("Belly Dancing","Dance",4.0,"DANCING",False,True,"MEDIUM"),
 ("Square Dancing","Dance",5.0,"DANCING",False,True,"MEDIUM"),
 ("Pole Dancing","Dance",5.0,"DANCING",False,True,"MEDIUM"),
]: add(*row)

# Cardio machines
for row in [
 ("Elliptical","Cardio Machines",5.0,"ELLIPTICAL",False,True,"MEDIUM"),
 ("Stair Climber","Cardio Machines",9.0,"STAIR_CLIMBING_MACHINE",False,True,"MEDIUM"),
 ("Arc Trainer","Cardio Machines",6.0,"ELLIPTICAL",False,True,"MEDIUM"),
 ("Air Bike","Cardio Machines",8.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Ski Erg","Cardio Machines",8.0,"OTHER_WORKOUT",False,False,"MEDIUM"),
 ("Rowing Machine","Cardio Machines",7.0,"ROWING_MACHINE",False,False,"MEDIUM"),
 ("Treadmill Incline Walk","Cardio Machines",7.0,"WALKING",False,True,"MEDIUM"),
 ("Stair Climbing","Cardio Machines",8.8,"STAIR_CLIMBING",False,True,"MEDIUM"),
]: add(*row)

# Household
for row in [
 ("House Cleaning","Household",3.3,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Vacuuming","Household",3.3,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Mopping","Household",3.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Sweeping","Household",3.3,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Window Cleaning","Household",3.2,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Laundry","Household",2.3,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Cooking","Household",2.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Washing Dishes","Household",2.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Moving Furniture","Household",5.8,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("House Painting","Household",3.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Carpet Cleaning","Household",3.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Garage Cleaning","Household",4.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Making Beds","Household",2.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Grocery Shopping","Household",2.3,"WALKING",True,True,"HIGH"),
 ("Childcare","Household",3.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Playing with Children","Household",4.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
]: add(*row)

# Gardening
for row in [
 ("Gardening","Gardening",3.8,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Mowing Lawn","Gardening",4.8,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Push Mowing","Gardening",5.5,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Weeding","Gardening",3.8,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Raking Leaves","Gardening",4.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Digging","Gardening",5.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Planting","Gardening",3.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Hedge Trimming","Gardening",4.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Chopping Wood","Gardening",6.3,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Wheelbarrow Work","Gardening",5.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Composting","Gardening",3.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
]: add(*row)

# Accessibility / mind / classes / other
for row in [
 ("Wheelchair Rolling","Accessibility",2.5,"WHEELCHAIR",True,False,"MEDIUM"),
 ("Adaptive Rowing","Accessibility",6.0,"ROWING_MACHINE",False,False,"MEDIUM"),
 ("Seated Aerobics","Accessibility",3.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Chair Yoga","Accessibility",2.0,"YOGA",False,False,"LOW"),
 ("Adaptive Cycling","Accessibility",6.0,"BIKING",True,False,"HIGH"),
 ("Aerobics Class","Fitness Classes",7.3,"EXERCISE_CLASS",False,True,"MEDIUM"),
 ("Dance Fitness Class","Fitness Classes",7.0,"DANCING",False,True,"MEDIUM"),
 ("Step Aerobics","Fitness Classes",7.0,"EXERCISE_CLASS",False,True,"MEDIUM"),
 ("Water Fitness Class","Fitness Classes",5.5,"OTHER_WORKOUT",False,False,"LOW"),
 ("Parkour","Adventure",8.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Slacklining","Adventure",3.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Trampoline","Adventure",4.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Metal Detecting","Hiking & Outdoors",2.5,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Foraging","Hiking & Outdoors",3.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Fly Fishing","Fishing & Hunting",3.5,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Fishing","Fishing & Hunting",3.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Hunting","Fishing & Hunting",5.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Construction Work","Workplace",4.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Farming","Workplace",5.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Forestry","Workplace",6.0,"OTHER_WORKOUT",True,True,"HIGH"),
 ("Manual Labor","Workplace",5.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Firewood Splitting","Workplace",6.0,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Furniture Assembly","Household",3.5,"OTHER_WORKOUT",False,True,"MEDIUM"),
 ("Standing Desk Work","Workplace",1.8,"OTHER_WORKOUT",False,False,"LOW"),
 ("Stroller Fitness","Fitness Classes",5.0,"OTHER_WORKOUT",True,True,"HIGH"),
]: add(*row)

REASONS = {
 "HIGH": "GPS + phone motion record your route, distance, pace, elevation and calories; technique and equipment load are not measured.",
 "MEDIUM": "Phone motion and barometer estimate distance, cadence and calories; GPS precision and exercise quality can vary.",
 "LOW": "Timer + MET estimate only; your phone cannot measure reps, form, load or water strokes.",
}
LOW_REASON = {
 "Yoga & Mobility": "Timer + MET estimate only; your phone cannot assess poses, flexibility or form.",
 "Pilates": "Timer + MET estimate only; your phone cannot assess control, form or reformer resistance.",
 "Mind & Body": "Timer + MET estimate only; your phone cannot measure breathing quality or mindfulness.",
 "Gym & Strength": "Timer + MET estimate only; your phone cannot measure reps, load or lifting form.",
 "Water Sports": "Timer + MET estimate only; your phone cannot measure water strokes, technique or pool laps.",
 "Combat Sports": "Timer + MET estimate only; your phone cannot measure strikes, grappling or sparring intensity.",
 "Racquet Sports": "Phone motion estimates movement and calories; rally counts and stroke quality are not measured.",
 "Household": "Phone motion estimates effort; cleaning intensity and load vary too much for precise calories.",
 "Gardening": "Phone motion estimates effort; tool use and soil conditions make calories approximate.",
 "Workplace": "Phone motion estimates movement; lifting and tool use are not measured.",
}
MEDIUM_REASON = {
 "Running": "Treadmill mode uses phone motion and cadence; distance and pace are estimates without GPS.",
 "Walking": "Treadmill mode uses phone motion and cadence; distance and pace are estimates without GPS.",
 "Cycling": "Indoor bike mode estimates calories from time and motion; phone cannot measure power or resistance.",
 "Team Sports": "Phone motion tracks movement; sport-specific actions such as jumps and throws are not measured.",
 "Racquet Sports": "Phone motion tracks court movement; rallies, strokes and score are not measured.",
 "Water Sports": "GPS follows the route where available; phone cannot measure strokes, depth or technique.",
 "Winter Sports": "Phone motion estimates activity; lift rides, snow conditions and technique affect accuracy.",
 "Hiking & Outdoors": "Phone motion and GPS estimate route; phone cannot measure pack weight or terrain difficulty.",
 "Fishing & Hunting": "GPS tracks your route; still periods and gear handling make effort estimates rough.",
 "Climbing": "Phone motion estimates time and movement; phone cannot measure route grade, protection or technique.",
 "Fitness Classes": "Phone motion estimates class effort; instructor intensity and equipment are not measured.",
 "Other": "Phone motion and timer estimate effort; the activity has no dedicated phone sensor profile.",
}

def slug(name):
    return re.sub(r"[^a-z0-9]+", "_", name.lower()).strip("_")

def keywords(name, cat):
    base = set(re.findall(r"[a-z0-9]+", (name + " " + cat).lower()))
    extra = {
        "Walking": ["walk","steps","hike","pedometer"],
        "Running": ["run","jog","pace","sprint"],
        "Cycling": ["bike","cycle","bicycle","ride"],
        "Gym & Strength": ["gym","lift","weights","strength"],
        "HIIT": ["interval","cardio","burn"],
        "Yoga & Mobility": ["stretch","flexibility","mobility"],
        "Pilates": ["core","reformer","barre"],
        "Racquet Sports": ["racket","racquet","court"],
        "Water Sports": ["swim","water","pool"],
        "Hiking & Outdoors": ["trail","outdoor","nature"],
        "Winter Sports": ["snow","winter","ski"],
        "Combat Sports": ["martial","fight","boxing"],
        "Dance": ["dance","music","cardio"],
        "Cardio Machines": ["gym","machine","indoor"],
        "Household": ["home","chores","cleaning"],
        "Gardening": ["garden","yard","outdoor"],
        "Accessibility": ["adaptive","wheelchair","seated"],
        "Mind & Body": ["calm","breathing","meditation"],
        "Fitness Classes": ["class","group","studio"],
        "Adventure": ["outdoor","fun","balance"],
        "Workplace": ["work","job","labor"],
        "Fishing & Hunting": ["outdoor","wild","nature"],
        "Equestrian": ["horse","riding","stable"],
    }.get(cat, [])
    return sorted(base | set(extra))

seen = set()
out = []
for w in W:
    wid = slug(w["name"])
    if wid in seen:
        raise SystemExit(f"duplicate id: {wid}")
    seen.add(wid)
    tier = w["tier"]
    idd = w["name"]
    if tier == "HIGH":
        reason = REASONS["HIGH"]
        if w["category"] == "Hiking & Outdoors":
            reason = "GPS + phone motion record route, distance, pace and elevation; pack weight and terrain difficulty are not measured."
        elif w["category"] == "Cycling":
            reason = "GPS + phone motion record route, speed, elevation and calories; power output is not measured."
        elif w["category"] in ("Team Sports", "Sports"):
            reason = "GPS + phone motion record movement, distance, pace and calories; sport-specific skills and score are not measured."
        elif w["category"] == "Skating":
            reason = "GPS + phone motion record route, speed and calories; trick quality and technique are not measured."
        elif w["category"] == "Winter Sports":
            reason = "GPS + phone motion record route, speed and elevation; lift rides and snow conditions affect calories."
        elif w["category"] == "Water Sports":
            reason = "GPS follows your open-water route; phone cannot measure strokes, depth or technique."
    elif tier == "MEDIUM":
        reason = MEDIUM_REASON.get(w["category"], REASONS["MEDIUM"])
    else:
        reason = LOW_REASON.get(w["category"], REASONS["LOW"])
    out.append({
        "id": wid,
        "name": idd,
        "category": w["category"],
        "searchKeywords": keywords(idd, w["category"]),
        "metValue": w["met"],
        "healthConnectExerciseType": w["hc"],
        "usesGps": w["gps"],
        "countsSteps": w["steps"],
        "reliabilityTier": tier,
        "reliabilityReason": reason,
    })

print("entries:", len(out))
assert len(out) >= 200
cats = {}
for x in out:
    cats[x["category"]] = cats.get(x["category"], 0) + 1
for k, v in sorted(cats.items(), key=lambda kv: -kv[1]):
    print(f"  {k}: {v}")
payload = {"version": 1, "workouts": out}
path = pathlib.Path("app/src/main/assets/workouts_catalog.json")
path.parent.mkdir(parents=True, exist_ok=True)
path.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n")
print("wrote", path, path.stat().st_size, "bytes")
