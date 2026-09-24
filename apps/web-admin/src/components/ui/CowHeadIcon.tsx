import React from 'react';
import cowLogoImg from '../../assets/cow-logo-square.png';

interface CowHeadIconProps extends React.ImgHTMLAttributes<HTMLImageElement> {
  className?: string;
}

export const CowHeadIcon: React.FC<CowHeadIconProps> = ({
  className = 'w-full h-full object-cover',
  alt = 'SmartCattle Logo',
  ...props
}) => {
  return (
    <img
      src={cowLogoImg}
      alt={alt}
      className={className}
      {...props}
    />
  );
};

export default CowHeadIcon;
