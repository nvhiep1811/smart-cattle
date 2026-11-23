import { useCallback, useState } from 'react';
import { router } from 'expo-router';
import { markOnboarded } from '../utils/flag';

export function useOnboardingState(totalSlides = 3) {
  const [currentSlide, setCurrentSlide] = useState(0);

  const finishOnboarding = useCallback(async () => {
    await markOnboarded();
    router.replace('/login');
  }, []);

  const nextSlide = useCallback(() => {
    if (currentSlide < totalSlides - 1) {
      setCurrentSlide((prev) => prev + 1);
    } else {
      void finishOnboarding();
    }
  }, [currentSlide, totalSlides, finishOnboarding]);

  return {
    currentSlide,
    setCurrentSlide,
    nextSlide,
    finishOnboarding,
  };
}
